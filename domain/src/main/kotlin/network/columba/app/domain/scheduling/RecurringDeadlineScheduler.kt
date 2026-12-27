package network.columba.app.domain.scheduling

import java.time.Clock
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Upper bound on one monotonic coroutine wait before wall time is rechecked.
 *
 * Android coroutine delays exclude deep sleep, and no app-wide broadcast reports
 * background wakes with the screen off. Rechecking wall time within one minute
 * bounds post-sleep deadline drift without polling every 30 seconds.
 */
const val WALL_CLOCK_RECHECK_BOUND_MS = 60_000L

/**
 * Inputs for one recurring deadline scheduling decision.
 *
 * [nowMs] is supplied by the worker from its injected [Clock]; callers reading
 * state directly should fill it with the current wall-clock millis.
 */
data class DeadlineScheduleState(
    val enabled: Boolean,
    val collectorConfigured: Boolean,
    val intervalSeconds: Int?,
    val lastSuccessAtMs: Long?,
    val lastAttemptAtMs: Long?,
    val nowMs: Long,
    val networkReady: Boolean,
    val operationInFlight: Boolean = false,
)

/** Explicit outcome of a recurring job scheduling decision. */
sealed interface DeadlineDecision {
    /** No job should exist (disabled, missing collector, or invalid interval). */
    data object Stop : DeadlineDecision

    /** Suspended until a readiness/configuration/operation change can unblock progress. */
    data object WaitForChange : DeadlineDecision

    /** Wait a strictly positive duration before re-evaluating. */
    data class Delay(val waitMs: Long) : DeadlineDecision

    /** Due and able to run; the caller executes once and advances the attempt anchor. */
    data class Execute(val deadlineAtMs: Long) : DeadlineDecision
}

/** Outcome reported by the recurring worker's execution callback. */
sealed interface DeadlineExecutionResult {
    /** The operation ran and advanced its attempt anchor. */
    data object Advanced : DeadlineExecutionResult

    /** Prerequisites changed before execution; wait for a wakeup and re-evaluate. */
    data object Deferred : DeadlineExecutionResult
}

/**
 * Pure deadline policy shared by telemetry send/request workers and sharing expiry.
 *
 * Interval bounds match `SettingsRepository` (60..86400 seconds). A due operation
 * while offline parks on change notifications instead of returning a zero delay.
 * Failed attempts advance the anchor just like successful ones so retries cannot
 * spin. Wait durations are capped at 24 hours only as a safety bound for corrupt
 * or future anchors and missed wall-clock broadcasts; valid intervals never add
 * intermediate 30-second wakes.
 */
object RecurringDeadlinePolicy {
    const val MIN_INTERVAL_SECONDS = 60
    const val MAX_INTERVAL_SECONDS = 86_400
    private const val MAX_SAFE_WAIT_MS = MAX_INTERVAL_SECONDS * 1000L

    fun isValidIntervalSeconds(intervalSeconds: Int?): Boolean =
        intervalSeconds != null && intervalSeconds in MIN_INTERVAL_SECONDS..MAX_INTERVAL_SECONDS

    fun decide(state: DeadlineScheduleState): DeadlineDecision {
        if (!state.enabled || !state.collectorConfigured || !isValidIntervalSeconds(state.intervalSeconds)) {
            return DeadlineDecision.Stop
        }
        if (state.operationInFlight) {
            return DeadlineDecision.WaitForChange
        }

        val intervalMs = state.intervalSeconds!!.toLong() * 1000L
        val anchor = maxOf(state.lastSuccessAtMs ?: 0L, state.lastAttemptAtMs ?: 0L, 0L)
        val deadlineAtMs = saturatingAdd(anchor, intervalMs)

        return when {
            state.nowMs >= deadlineAtMs ->
                if (state.networkReady) {
                    DeadlineDecision.Execute(deadlineAtMs)
                } else {
                    DeadlineDecision.WaitForChange
                }
            state.nowMs < 0L -> DeadlineDecision.Delay(MAX_SAFE_WAIT_MS)
            else -> DeadlineDecision.Delay(minOf(deadlineAtMs - state.nowMs, MAX_SAFE_WAIT_MS))
        }
    }

    private fun saturatingAdd(
        anchorMs: Long,
        intervalMs: Long,
    ): Long =
        if (anchorMs > Long.MAX_VALUE - intervalMs) {
            Long.MAX_VALUE
        } else {
            anchorMs + intervalMs
        }
}

/**
 * Versioned wakeup signal that closes the lost-wakeup race: callers capture
 * [currentVersion] before reading state and wait for any later increment.
 */
class WakeupGate {
    private val version = MutableStateFlow(0L)

    val currentVersion: Long get() = version.value

    fun signal() {
        version.update { it + 1 }
    }

    suspend fun awaitChangeAfter(observedVersion: Long) {
        version.first { it != observedVersion }
    }
}

/**
 * Suspendable recurring deadline worker. Raw `delay`/readiness loops belong in
 * this abstraction (or its app-level wrapper) so scheduling branches stay
 * testable with virtual time and fake clocks.
 */
class RecurringDeadlineWorker(
    private val timeProvider: Clock,
    private val wakeup: WakeupGate,
    private val wallClockRecheckBoundMs: Long = Long.MAX_VALUE,
) {
    init {
        require(wallClockRecheckBoundMs > 0L) { "wallClockRecheckBoundMs must be positive" }
    }

    suspend fun run(
        readState: () -> DeadlineScheduleState,
        execute: suspend () -> DeadlineExecutionResult,
        onDecision: (DeadlineDecision) -> Unit = {},
    ): Unit {
        while (currentCoroutineContext().isActive) {
            val observedVersion = wakeup.currentVersion
            val state = readState().copy(nowMs = timeProvider.millis())
            when (val decision = RecurringDeadlinePolicy.decide(state)) {
                DeadlineDecision.Stop -> {
                    onDecision(decision)
                    return
                }

                DeadlineDecision.WaitForChange -> {
                    onDecision(decision)
                    wakeup.awaitChangeAfter(observedVersion)
                }

                is DeadlineDecision.Delay -> {
                    onDecision(decision)
                    val waitMs = minOf(decision.waitMs, wallClockRecheckBoundMs)
                    withTimeoutOrNull(waitMs) {
                        wakeup.awaitChangeAfter(observedVersion)
                    }
                    // Timeout (deadline reached) or wakeup (prerequisites changed):
                    // either way re-read state on the next iteration.
                }

                is DeadlineDecision.Execute -> {
                    onDecision(decision)
                    val result = execute()
                    if (result is DeadlineExecutionResult.Deferred) {
                        wakeup.awaitChangeAfter(observedVersion)
                    }
                }
            }
        }
    }
}
