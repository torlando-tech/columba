package network.columba.app.viewmodel

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PresentationLifetimeTest {
    @Test
    fun lastPauseCancelsChildrenAndRecoveryCanOutliveScreens() = runTest {
        val lifetime = PresentationLifetime()
        val recovery = MutableStateFlow(SettingsState())
        var starts = 0
        var cancellations = 0
        val job = launch {
            lifetime.repeatWhileVisible(recovery) {
                starts++
                launch {
                    try {
                        awaitCancellation()
                    } finally {
                        cancellations++
                    }
                }
            }
        }
        runCurrent()
        assertEquals(0, starts)
        val owner = Any()
        repeat(20) {
            lifetime.setResumed(owner, true)
            runCurrent()
            lifetime.setResumed(owner, true)
            lifetime.setResumed(this, true)
            runCurrent()
            lifetime.setResumed(owner, false)
            runCurrent()
            assertEquals(it + 1, starts)
            assertEquals(it, cancellations)
            lifetime.setResumed(this, false)
            runCurrent()
            assertEquals(starts, cancellations)
        }
        recovery.value = SettingsState(isSharedInstance = true)
        runCurrent()
        lifetime.setResumed(owner, true)
        runCurrent()
        lifetime.setResumed(owner, false)
        runCurrent()
        assertEquals(21, starts)
        assertEquals(20, cancellations)
        recovery.value = SettingsState()
        runCurrent()
        assertEquals(21, cancellations)
        job.cancelAndJoin()
    }
}
