package network.columba.app.test

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.ComposeTestRule

/**
 * A deterministic recomposition trigger a rendered fixture's composition reads.
 *
 * Bumping [tick] recomposes every composable that reads it — the same thing an
 * ordinary, legitimate state change (a flow emission, a callback mutating the
 * fixture) does to a real screen. That is the point: the "recompositional
 * transparency" class of bugs (#1568) are effects keyed on objects rebuilt
 * during recomposition, whose cleanup re-runs — cancelling recordings, closing
 * playback, dropping in-flight work — on a recomposition the state change did
 * not semantically require. No test forced recomposition between interactions,
 * so the class had no generic defense; this is it.
 *
 * The trigger is a plain snapshot state the composition reads, bumped from the
 * test thread before [ComposeTestRule.waitForIdle]: compose test rules run the
 * composition single-threaded on an already-settled frame, so a bump-then-wait
 * is fully deterministic — zero flakes by construction, unlike clock- or
 * frame-based recomposition stressors.
 *
 * Fixture integration ([ChatsScreenFixture], [ContactsScreenFixture]): the
 * fixture reads [tick] inside its `Render`, and its `churn(rule)` helper bumps
 * + waits. Tests call it between interactions by default; wrap a sequence in
 * [withoutChurn] when a test must assert an intermediate state that churn
 * itself would disturb.
 *
 * Test-only: nothing here may be referenced from production sources.
 */
class RecompositionChurn {
    /** Monotonic bump counter; every change recomposes readers exactly once. */
    var tick: Int by mutableIntStateOf(0)
        private set

    /** Gate for [withoutChurn]; churn helpers no-op while this is false. */
    var enabled: Boolean = true

    /** Bump once. Callers follow with [ComposeTestRule.waitForIdle] via the fixture helpers. */
    fun bump() {
        tick++
    }
}

/**
 * Forces one recomposition of the rendered screen and waits for it to settle.
 *
 * The churn contract this exercises: recomposition must be observationally
 * silent except for changes the state itself requires. Call it between
 * interactions, then assert whatever the interaction under test established
 * still holds (a recording still active, a dialog still open, a counter not
 * re-run). No-op while the fixture is inside `churn.withoutChurn { }` — the
 * opt-out for tests asserting intermediate states churn itself would disturb.
 */
fun ComposeTestRule.churn(churn: RecompositionChurn) {
    if (!churn.enabled) return
    churn.bump()
    waitForIdle()
}

/**
 * Runs [block] with churn suppressed: [ComposeTestRule.churn] (and any fixture
 * helper built on it) no-ops for the duration. Use only for tests that assert
 * an intermediate state churn would disturb; the default is churn ON.
 */
inline fun <R> RecompositionChurn.withoutChurn(block: () -> R): R {
    val previous = enabled
    enabled = false
    try {
        return block()
    } finally {
        enabled = previous
    }
}
