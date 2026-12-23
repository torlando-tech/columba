package network.columba.app.domain.scheduling

import java.time.Clock
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull

/** Inputs for scheduling the earliest finite sharing-session expiry. */
data class ExpiryScheduleState(
    val earliestEndTimeMs: Long?,
    val nowMs: Long,
)

/** Explicit outcome of a one-shot expiry timer decision. */
sealed interface ExpiryDecision {
    /** No finite session exists, so no expiry timer should remain armed. */
    data object Stop : ExpiryDecision

    /** Wait a strictly positive duration before re-evaluating expiry. */
    data class Delay(
        val waitMs: Long,
    ) : ExpiryDecision

    /** The earliest session is past its expiry boundary and must be expired. */
    data class Execute(
        val expiredEndTimeMs: Long,
    ) : ExpiryDecision
}

/**
 * Pure expiry policy preserving the existing strict boundary (`endTime < now`).
 * Expiry becomes true at `endTime + 1`; equality therefore delays 1 ms instead
 * of returning zero. Far-future/corrupt anchors use the same 24-hour safety cap
 * as recurring deadline work, and Long.MAX anchors saturate instead of wrapping.
 */
object ExpiryDeadlinePolicy {
    const val EXPIRY_STEP_MS = 1L
    const val MAX_SAFE_WAIT_MS = RecurringDeadlinePolicy.MAX_INTERVAL_SECONDS * 1000L

    fun decide(state: ExpiryScheduleState): ExpiryDecision {
        val earliestEndTimeMs = state.earliestEndTimeMs ?: return ExpiryDecision.Stop
        val expiryBoundaryMs = saturatingAdd(earliestEndTimeMs, EXPIRY_STEP_MS)
        if (state.nowMs >= expiryBoundaryMs) {
            return ExpiryDecision.Execute(earliestEndTimeMs)
        }

        val remainingMs =
            if (state.nowMs < 0L) {
                MAX_SAFE_WAIT_MS
            } else {
                minOf(expiryBoundaryMs - state.nowMs, MAX_SAFE_WAIT_MS)
            }
        return ExpiryDecision.Delay(remainingMs.coerceAtLeast(1L))
    }

    private fun saturatingAdd(
        value: Long,
        addend: Long,
    ): Long =
        if (value > Long.MAX_VALUE - addend) {
            Long.MAX_VALUE
        } else {
            value + addend
        }
}

/**
 * Suspends until the earliest finite expiry or a session/wall-clock wakeup.
 * Execute callbacks should expire sessions and re-read state on the next loop;
 * edits signal [WakeupGate] so the timer re-arms for the new earliest expiry.
 */
class ExpiryDeadlineWorker(
    private val timeProvider: Clock,
    private val wakeup: WakeupGate,
    private val wallClockRecheckBoundMs: Long = Long.MAX_VALUE,
) {
    init {
        require(wallClockRecheckBoundMs > 0L) { "wallClockRecheckBoundMs must be positive" }
    }

    suspend fun run(
        readState: () -> ExpiryScheduleState,
        execute: suspend () -> Unit,
        onDecision: (ExpiryDecision) -> Unit = {},
    ): Unit {
        while (currentCoroutineContext().isActive) {
            val observedVersion = wakeup.currentVersion
            val state = readState().copy(nowMs = timeProvider.millis())
            when (val decision = ExpiryDeadlinePolicy.decide(state)) {
                ExpiryDecision.Stop -> {
                    onDecision(decision)
                    return
                }

                is ExpiryDecision.Delay -> {
                    onDecision(decision)
                    val waitMs = minOf(decision.waitMs, wallClockRecheckBoundMs)
                    withTimeoutOrNull(waitMs) {
                        wakeup.awaitChangeAfter(observedVersion)
                    }
                }

                is ExpiryDecision.Execute -> {
                    onDecision(decision)
                    execute()
                }
            }
        }
    }
}
