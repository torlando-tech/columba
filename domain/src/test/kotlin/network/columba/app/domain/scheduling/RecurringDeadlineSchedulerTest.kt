package network.columba.app.domain.scheduling

import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RecurringDeadlineSchedulerTest {
    private val baseTimeMs = 1_000_000L

    @Test
    fun `policy stops disabled missing collector invalid interval and in-flight precedence`() {
        val disabled =
            DeadlineScheduleState(
                enabled = false,
                collectorConfigured = true,
                intervalSeconds = 300,
                lastSuccessAtMs = baseTimeMs,
                lastAttemptAtMs = null,
                nowMs = baseTimeMs,
                networkReady = true,
            )
        assertEquals(DeadlineDecision.Stop, RecurringDeadlinePolicy.decide(disabled))

        val withoutCollector = disabled.copy(enabled = true, collectorConfigured = false)
        assertEquals(DeadlineDecision.Stop, RecurringDeadlinePolicy.decide(withoutCollector))

        val invalidCases =
            listOf(
                null,
                -1,
                0,
                1,
                59,
                86_401,
            )
        invalidCases.forEach { interval ->
            assertEquals(
                "interval=$interval must stop",
                DeadlineDecision.Stop,
                RecurringDeadlinePolicy.decide(disabled.copy(enabled = true, intervalSeconds = interval)),
            )
            assertFalse(RecurringDeadlinePolicy.isValidIntervalSeconds(interval))
        }

        assertTrue(RecurringDeadlinePolicy.isValidIntervalSeconds(60))
        assertTrue(RecurringDeadlinePolicy.isValidIntervalSeconds(86_400))

        val inFlight = disabled.copy(enabled = true, operationInFlight = true, intervalSeconds = 0)
        assertEquals(
            "Stop still wins over in-flight",
            DeadlineDecision.Stop,
            RecurringDeadlinePolicy.decide(inFlight),
        )
        val validInFlight = disabled.copy(enabled = true, operationInFlight = true)
        assertEquals(DeadlineDecision.WaitForChange, RecurringDeadlinePolicy.decide(validInFlight))
    }

    @Test
    fun `policy parks due offline work and executes once due online without zero delay`() {
        val dueOffline =
            DeadlineScheduleState(
                enabled = true,
                collectorConfigured = true,
                intervalSeconds = 300,
                lastSuccessAtMs = baseTimeMs,
                lastAttemptAtMs = null,
                nowMs = baseTimeMs + 300_000L,
                networkReady = false,
            )
        assertEquals(DeadlineDecision.WaitForChange, RecurringDeadlinePolicy.decide(dueOffline))

        val dueOnline = dueOffline.copy(networkReady = true)
        assertEquals(
            DeadlineDecision.Execute(baseTimeMs + 300_000L),
            RecurringDeadlinePolicy.decide(dueOnline),
        )

        val notDue =
            DeadlineScheduleState(
                enabled = true,
                collectorConfigured = true,
                intervalSeconds = 300,
                lastSuccessAtMs = baseTimeMs,
                lastAttemptAtMs = null,
                nowMs = baseTimeMs + 299_999L,
                networkReady = true,
            )
        assertEquals(DeadlineDecision.Delay(1L), RecurringDeadlinePolicy.decide(notDue))

        val notDueOffline = notDue.copy(nowMs = baseTimeMs + 240_000L, networkReady = false)
        assertEquals(DeadlineDecision.Delay(60_000L), RecurringDeadlinePolicy.decide(notDueOffline))
    }

    @Test
    fun `policy uses later success or attempt anchor and interval edits`() {
        val laterAttempt =
            DeadlineScheduleState(
                enabled = true,
                collectorConfigured = true,
                intervalSeconds = 300,
                lastSuccessAtMs = baseTimeMs,
                lastAttemptAtMs = baseTimeMs + 200_000L,
                nowMs = baseTimeMs + 499_999L,
                networkReady = true,
            )
        assertEquals(
            DeadlineDecision.Delay(1L),
            RecurringDeadlinePolicy.decide(laterAttempt),
        )
        assertEquals(
            DeadlineDecision.Execute(baseTimeMs + 500_000L),
            RecurringDeadlinePolicy.decide(laterAttempt.copy(nowMs = baseTimeMs + 500_000L)),
        )

        val changedAtMinuteFour =
            DeadlineScheduleState(
                enabled = true,
                collectorConfigured = true,
                intervalSeconds = 300,
                lastSuccessAtMs = baseTimeMs,
                lastAttemptAtMs = null,
                nowMs = baseTimeMs + 240_000L,
                networkReady = true,
            )
        assertEquals(DeadlineDecision.Delay(60_000L), RecurringDeadlinePolicy.decide(changedAtMinuteFour))
        assertEquals(
            DeadlineDecision.Execute(baseTimeMs + 60_000L),
            RecurringDeadlinePolicy.decide(changedAtMinuteFour.copy(intervalSeconds = 60)),
        )
        assertEquals(
            DeadlineDecision.Delay(360_000L),
            RecurringDeadlinePolicy.decide(changedAtMinuteFour.copy(intervalSeconds = 600)),
        )
    }

    @Test
    fun `policy saturates overflow timestamps and caps wait at 24 hours`() {
        val maxIntervalWait =
            DeadlineScheduleState(
                enabled = true,
                collectorConfigured = true,
                intervalSeconds = 86_400,
                lastSuccessAtMs = 0L,
                lastAttemptAtMs = null,
                nowMs = 0L,
                networkReady = true,
            )
        assertEquals(
            DeadlineDecision.Delay(86_400_000L),
            RecurringDeadlinePolicy.decide(maxIntervalWait),
        )

        val overflowAnchor =
            DeadlineScheduleState(
                enabled = true,
                collectorConfigured = true,
                intervalSeconds = 60,
                lastSuccessAtMs = Long.MAX_VALUE - 10L,
                lastAttemptAtMs = null,
                nowMs = baseTimeMs,
                networkReady = true,
            )
        assertEquals(
            DeadlineDecision.Delay(86_400_000L),
            RecurringDeadlinePolicy.decide(overflowAnchor),
        )

        val overflowAtMax =
            overflowAnchor.copy(
                lastSuccessAtMs = Long.MAX_VALUE,
                nowMs = Long.MAX_VALUE,
                networkReady = true,
            )
        assertEquals(
            DeadlineDecision.Execute(Long.MAX_VALUE),
            RecurringDeadlinePolicy.decide(overflowAtMax),
        )

        val negativeClock =
            maxIntervalWait.copy(
                intervalSeconds = 300,
                lastSuccessAtMs = null,
                nowMs = Long.MIN_VALUE,
            )
        assertEquals(
            DeadlineDecision.Delay(86_400_000L),
            RecurringDeadlinePolicy.decide(negativeClock),
        )
    }

    @Test
    fun `worker stops without waiting or executing`() =
        runTest {
            val clock = schedulerBackedClock()
            val gate = WakeupGate()
            val decisions = mutableListOf<DeadlineDecision>()
            var executions = 0
            val job =
                launch {
                    RecurringDeadlineWorker(clock, gate).run(
                        readState = {
                            DeadlineScheduleState(
                                enabled = false,
                                collectorConfigured = true,
                                intervalSeconds = 300,
                                lastSuccessAtMs = baseTimeMs,
                                lastAttemptAtMs = null,
                                nowMs = 0L,
                                networkReady = true,
                            )
                        },
                        execute = {
                            executions++
                            DeadlineExecutionResult.Advanced
                        },
                        onDecision = { decisions += it },
                    )
                }

            runCurrent()
            assertTrue(job.isCompleted)
            assertEquals(listOf<DeadlineDecision>(DeadlineDecision.Stop), decisions)
            assertEquals(0, executions)
        }

    @Test
    fun `worker parks due offline work for an hour then resumes once on readiness`() =
        runTest {
            val clock = schedulerBackedClock()
            val gate = WakeupGate()
            val decisions = mutableListOf<DeadlineDecision>()
            var executions = 0
            var ready = false
            var lastAttemptAtMs: Long? = null

            val job =
                launch {
                    RecurringDeadlineWorker(clock, gate).run(
                        readState = {
                            DeadlineScheduleState(
                                enabled = true,
                                collectorConfigured = true,
                                intervalSeconds = 300,
                                lastSuccessAtMs = baseTimeMs - 300_000L,
                                lastAttemptAtMs = lastAttemptAtMs,
                                nowMs = 0L,
                                networkReady = ready,
                            )
                        },
                        execute = {
                            executions++
                            lastAttemptAtMs = clock.millis()
                            DeadlineExecutionResult.Advanced
                        },
                        onDecision = { decisions += it },
                    )
                }

            runCurrent()
            assertEquals(listOf<DeadlineDecision>(DeadlineDecision.WaitForChange), decisions)

            // One hour offline while parked: no decisions and no operations.
            advanceTimeBy(3_600_000L)
            runCurrent()
            assertEquals(1, decisions.size)
            assertEquals(0, executions)

            ready = true
            gate.signal()
            runCurrent()
            assertEquals(1, executions)
            assertEquals(
                listOf(
                    DeadlineDecision.WaitForChange,
                    DeadlineDecision.Execute(baseTimeMs),
                    DeadlineDecision.Delay(300_000L),
                ),
                decisions,
            )

            // Next deadline is anchored at the attempt time, not one hour ago.
            advanceTimeBy(299_999L)
            runCurrent()
            assertEquals(1, executions)
            advanceTimeBy(1L)
            runCurrent()
            assertEquals(2, executions)
            assertEquals(DeadlineDecision.Delay(300_000L), decisions.last())

            job.cancelAndJoin()
        }

    @Test
    fun `worker waits a positive delay and executes at the exact deadline boundary`() =
        runTest {
            val clock = schedulerBackedClock()
            val gate = WakeupGate()
            val decisions = mutableListOf<DeadlineDecision>()
            var executions = 0
            var lastAttemptAtMs: Long? = null

            val job =
                launch {
                    RecurringDeadlineWorker(clock, gate).run(
                        readState = {
                            DeadlineScheduleState(
                                enabled = true,
                                collectorConfigured = true,
                                intervalSeconds = 300,
                                lastSuccessAtMs = baseTimeMs,
                                lastAttemptAtMs = lastAttemptAtMs,
                                nowMs = 0L,
                                networkReady = true,
                            )
                        },
                        execute = {
                            executions++
                            lastAttemptAtMs = clock.millis()
                            DeadlineExecutionResult.Advanced
                        },
                        onDecision = { decisions += it },
                    )
                }

            runCurrent()
            assertEquals(listOf<DeadlineDecision>(DeadlineDecision.Delay(300_000L)), decisions)

            advanceTimeBy(299_999L)
            runCurrent()
            assertEquals(0, executions)

            advanceTimeBy(1L)
            runCurrent()
            assertEquals(1, executions)
            assertEquals(
                DeadlineDecision.Execute(baseTimeMs + 300_000L),
                decisions[1],
            )
            assertEquals(DeadlineDecision.Delay(300_000L), decisions[2])
            assertEquals(1, decisions.count { it is DeadlineDecision.Execute })

            job.cancelAndJoin()
        }

    @Test
    fun `worker re-evaluates on interval edits without cancelling a pending wait`() =
        runTest {
            val clock = schedulerBackedClock()
            val gate = WakeupGate()
            val decisions = mutableListOf<DeadlineDecision>()
            var executions = 0
            var intervalSeconds = 300
            var lastAttemptAtMs: Long? = null

            val worker = RecurringDeadlineWorker(clock, gate)
            val job =
                launch {
                    worker.run(
                        readState = {
                            DeadlineScheduleState(
                                enabled = true,
                                collectorConfigured = true,
                                intervalSeconds = intervalSeconds,
                                lastSuccessAtMs = baseTimeMs,
                                lastAttemptAtMs = lastAttemptAtMs,
                                nowMs = 0L,
                                networkReady = true,
                            )
                        },
                        execute = {
                            executions++
                            lastAttemptAtMs = clock.millis()
                            DeadlineExecutionResult.Advanced
                        },
                        onDecision = { decisions += it },
                    )
                }

            runCurrent()
            assertEquals(listOf<DeadlineDecision>(DeadlineDecision.Delay(300_000L)), decisions)

            advanceTimeBy(240_000L)
            runCurrent()
            intervalSeconds = 600
            gate.signal()
            runCurrent()
            assertEquals(listOf<DeadlineDecision>(DeadlineDecision.Delay(360_000L)), decisions.takeLast(1))
            assertEquals(0, executions)

            intervalSeconds = 60
            gate.signal()
            runCurrent()
            assertEquals(1, executions)
            assertEquals(DeadlineDecision.Execute(baseTimeMs + 60_000L), decisions[decisions.size - 2])
            assertEquals(DeadlineDecision.Delay(60_000L), decisions.last())

            job.cancelAndJoin()
        }

    @Test
    fun `worker reacts to wall clock jump forward`() =
        runTest {
            val clock = schedulerBackedClock()
            val gate = WakeupGate()
            val decisions = mutableListOf<DeadlineDecision>()
            var executions = 0
            var lastAttemptAtMs: Long? = null

            val job =
                launch {
                    RecurringDeadlineWorker(clock, gate).run(
                        readState = {
                            DeadlineScheduleState(
                                enabled = true,
                                collectorConfigured = true,
                                intervalSeconds = 300,
                                lastSuccessAtMs = baseTimeMs,
                                lastAttemptAtMs = lastAttemptAtMs,
                                nowMs = 0L,
                                networkReady = true,
                            )
                        },
                        execute = {
                            executions++
                            lastAttemptAtMs = clock.millis()
                            DeadlineExecutionResult.Advanced
                        },
                        onDecision = { decisions += it },
                    )
                }

            runCurrent()
            assertEquals(DeadlineDecision.Delay(300_000L), decisions.single())

            advanceTimeBy(60_000L)
            runCurrent()

            // Forward jump past deadline: wake immediately, execute once before
            // the original monotonic timeout would have fired.
            clock.advance(300_000L)
            gate.signal()
            runCurrent()
            assertEquals(1, executions)
            assertEquals(
                DeadlineDecision.Execute(baseTimeMs + 300_000L),
                decisions[decisions.size - 2],
            )
            assertEquals(DeadlineDecision.Delay(300_000L), decisions.last())

            job.cancelAndJoin()
        }

    @Test
    fun `worker reacts to wall clock jump backward`() =
        runTest {
            val clock = schedulerBackedClock()
            val gate = WakeupGate()
            val decisions = mutableListOf<DeadlineDecision>()
            var attempts = 0
            var lastAttemptAtMs: Long? = null

            val job =
                launch {
                    RecurringDeadlineWorker(clock, gate).run(
                        readState = {
                            DeadlineScheduleState(
                                enabled = true,
                                collectorConfigured = true,
                                intervalSeconds = 300,
                                lastSuccessAtMs = baseTimeMs,
                                lastAttemptAtMs = lastAttemptAtMs,
                                nowMs = 0L,
                                networkReady = true,
                            )
                        },
                        execute = {
                            attempts++
                            lastAttemptAtMs = clock.millis()
                            DeadlineExecutionResult.Advanced
                        },
                        onDecision = { decisions += it },
                    )
                }

            runCurrent()
            advanceTimeBy(60_000L)
            runCurrent()

            // Backward jump extends the wait; advancing past the old timeout point
            // proves the worker still does not execute early.
            clock.advance(-120_000L)
            gate.signal()
            runCurrent()
            assertEquals(DeadlineDecision.Delay(360_000L), decisions.last())
            assertEquals(0, attempts)

            advanceTimeBy(240_000L)
            runCurrent()
            assertEquals(0, attempts)

            advanceTimeBy(120_000L)
            runCurrent()
            assertEquals(1, attempts)

            job.cancelAndJoin()
        }

    @Test
    fun `worker does not lose a wakeup that lands during state read`() =
        runTest {
            val clock = schedulerBackedClock()
            val gate = WakeupGate()
            val decisions = mutableListOf<DeadlineDecision>()
            var reads = 0
            var ready = false
            var lastAttemptAtMs: Long? = null
            var executions = 0

            val job =
                launch {
                    RecurringDeadlineWorker(clock, gate).run(
                        readState = {
                            reads++
                            if (reads == 1) {
                                // Simulate a wakeup that lands between version capture
                                // and registration on the change signal.
                                gate.signal()
                            } else {
                                ready = true
                            }
                            DeadlineScheduleState(
                                enabled = true,
                                collectorConfigured = true,
                                intervalSeconds = 300,
                                lastSuccessAtMs = baseTimeMs - 300_000L,
                                lastAttemptAtMs = lastAttemptAtMs,
                                nowMs = 0L,
                                networkReady = ready,
                            )
                        },
                        execute = {
                            executions++
                            lastAttemptAtMs = clock.millis()
                            DeadlineExecutionResult.Advanced
                        },
                        onDecision = { decisions += it },
                    )
                }

            runCurrent()
            assertEquals(1, executions)
            assertEquals(
                listOf(
                    DeadlineDecision.WaitForChange,
                    DeadlineDecision.Execute(baseTimeMs),
                    DeadlineDecision.Delay(300_000L),
                ),
                decisions,
            )

            job.cancelAndJoin()
        }

    @Test
    fun `worker deferred execution waits for a change instead of spinning`() =
        runTest {
            val clock = schedulerBackedClock()
            val gate = WakeupGate()
            val decisions = mutableListOf<DeadlineDecision>()
            var executions = 0
            var deferNext = true
            var lastAttemptAtMs: Long? = null

            val job =
                launch {
                    RecurringDeadlineWorker(clock, gate).run(
                        readState = {
                            DeadlineScheduleState(
                                enabled = true,
                                collectorConfigured = true,
                                intervalSeconds = 300,
                                lastSuccessAtMs = baseTimeMs - 300_000L,
                                lastAttemptAtMs = lastAttemptAtMs,
                                nowMs = 0L,
                                networkReady = true,
                            )
                        },
                        execute = {
                            executions++
                            if (deferNext) {
                                deferNext = false
                                DeadlineExecutionResult.Deferred
                            } else {
                                lastAttemptAtMs = clock.millis()
                                DeadlineExecutionResult.Advanced
                            }
                        },
                        onDecision = { decisions += it },
                    )
                }

            runCurrent()
            assertEquals(listOf<DeadlineDecision>(DeadlineDecision.Execute(baseTimeMs)), decisions)
            assertEquals(1, executions)

            advanceTimeBy(300_000L)
            runCurrent()
            assertEquals("parked on wakeup despite time passing", 1, executions)
            assertEquals(1, decisions.size)

            gate.signal()
            runCurrent()
            assertEquals(2, executions)
            assertEquals(DeadlineDecision.Delay(300_000L), decisions.last())

            job.cancelAndJoin()
        }

    @Test
    fun `worker propagates cancellation while suspended`() =
        runTest {
            val clock = schedulerBackedClock()
            val gate = WakeupGate()
            var observedCancellation = false
            var executions = 0

            val job =
                launch {
                    try {
                        RecurringDeadlineWorker(clock, gate).run(
                            readState = {
                                DeadlineScheduleState(
                                    enabled = true,
                                    collectorConfigured = true,
                                    intervalSeconds = 300,
                                    lastSuccessAtMs = baseTimeMs,
                                    lastAttemptAtMs = null,
                                    nowMs = 0L,
                                    networkReady = false,
                                )
                            },
                            execute = {
                                executions++
                                DeadlineExecutionResult.Advanced
                            },
                        )
                    } catch (e: CancellationException) {
                        observedCancellation = true
                        throw e
                    }
                }

            runCurrent()
            assertTrue(observedCancellation.not() && job.isActive)
            job.cancelAndJoin()
            assertTrue(observedCancellation)
            assertEquals(0, executions)
        }

    @Test
    fun `two hours at thirty minute intervals counts waits and operations separately`() =
        runTest {
            val clock = schedulerBackedClock()
            val gate = WakeupGate()
            val decisions = mutableListOf<DeadlineDecision>()
            var executions = 0
            var lastAttemptAtMs: Long? = baseTimeMs

            val job =
                launch {
                    RecurringDeadlineWorker(clock, gate).run(
                        readState = {
                            DeadlineScheduleState(
                                enabled = true,
                                collectorConfigured = true,
                                intervalSeconds = 1800,
                                lastSuccessAtMs = baseTimeMs,
                                lastAttemptAtMs = lastAttemptAtMs,
                                nowMs = 0L,
                                networkReady = true,
                            )
                        },
                        execute = {
                            executions++
                            lastAttemptAtMs = clock.millis()
                            DeadlineExecutionResult.Advanced
                        },
                        onDecision = { decisions += it },
                    )
                }

            runCurrent()
            assertEquals(DeadlineDecision.Delay(1_800_000L), decisions.single())

            // Two hours at 30-minute interval => four due operations at boundaries.
            advanceTimeBy(120 * 60_000L)
            runCurrent()

            assertEquals(4, executions)
            assertEquals(4, decisions.count { it is DeadlineDecision.Execute })
            assertEquals("no 30-second intermediate ticks", 5, decisions.count { it is DeadlineDecision.Delay })
            assertEquals(0, decisions.count { it is DeadlineDecision.WaitForChange })
            assertEquals(4, decisions.count { it is DeadlineDecision.Execute && it.deadlineAtMs >= baseTimeMs })

            job.cancelAndJoin()
        }

    private fun TestScope.schedulerBackedClock(): SchedulerMutableClock =
        SchedulerMutableClock(baseTimeMs - testScheduler.currentTime).also { it.scheduler = testScheduler }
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
