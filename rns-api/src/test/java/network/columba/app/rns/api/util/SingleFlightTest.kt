package network.columba.app.rns.api.util

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SingleFlightTest {
    @Test
    fun `simultaneous callers for one key share the leader result`() =
        runTest {
            val flight = SingleFlight<String, Int>()
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            var executions = 0

            val leader =
                async {
                    flight.run("mac") {
                        executions++
                        started.complete(Unit)
                        release.await()
                        42
                    }
                }
            runCurrent()
            assertTrue(started.isCompleted)

            val waiter = async { flight.run("mac") { error("must not execute second block") } }
            runCurrent()
            assertFalse(waiter.isCompleted)

            release.complete(Unit)
            assertEquals(42, leader.await())
            assertEquals(42, waiter.await())
            assertEquals(1, executions)
        }

    @Test
    fun `completed reads are not cached for later sequential calls`() =
        runTest {
            val flight = SingleFlight<String, Int>()
            var executions = 0
            assertEquals(
                1,
                flight.run("mac") {
                    executions++
                    1
                },
            )
            assertEquals(
                2,
                flight.run("mac") {
                    executions++
                    2
                },
            )
            assertEquals(2, executions)
        }

    @Test
    fun `different keys run independently and never share a result`() =
        runTest {
            val flight = SingleFlight<String, String>()
            val macStarted = CompletableDeferred<Unit>()
            val macRelease = CompletableDeferred<Unit>()
            var macExecutions = 0
            var tcpExecutions = 0

            val mac =
                async {
                    flight.run("mac") {
                        macExecutions++
                        macStarted.complete(Unit)
                        macRelease.await()
                        "mac-result"
                    }
                }
            runCurrent()
            assertTrue(macStarted.isCompleted)
            val tcp =
                async {
                    flight.run("tcp") {
                        tcpExecutions++
                        "tcp-result"
                    }
                }
            runCurrent()
            assertEquals("tcp-result", tcp.await())
            macRelease.complete(Unit)
            assertEquals("mac-result", mac.await())
            assertEquals(1, macExecutions)
            assertEquals(1, tcpExecutions)
        }

    @Test
    fun `leader failure propagates to waiters and later call retries fresh`() =
        runTest {
            supervisorScope {
                val flight = SingleFlight<String, Int>()
                val started = CompletableDeferred<Unit>()
                val release = CompletableDeferred<Unit>()
                var executions = 0
                val failure = IllegalStateException("lookup failed")

                val leader =
                    async {
                        flight.run("mac") {
                            executions++
                            started.complete(Unit)
                            release.await()
                            throw failure
                        }
                    }
                runCurrent()
                assertTrue(started.isCompleted)
                val waiter = async { flight.run("mac") { error("should not run") } }
                runCurrent()
                release.complete(Unit)

                val leaderFailure = runCatching { leader.await() }.exceptionOrNull()
                val waiterFailure = runCatching { waiter.await() }.exceptionOrNull()
                assertTrue(leaderFailure is IllegalStateException)
                assertTrue(waiterFailure is IllegalStateException)
                assertEquals(failure.message, leaderFailure?.message)
                assertEquals(failure.message, waiterFailure?.message)
                assertEquals(1, executions)

                assertEquals(
                    7,
                    flight.run("mac") {
                        executions++
                        7
                    },
                )
                assertEquals(2, executions)
            }
        }

    @Test
    fun `leader cancellation completes waiters exceptionally and next call starts fresh`() =
        runTest {
            val flight = SingleFlight<String, Int>()
            val started = CompletableDeferred<Unit>()
            val never = CompletableDeferred<Unit>()
            var executions = 0

            val leader =
                async {
                    flight.run("mac") {
                        executions++
                        started.complete(Unit)
                        never.await()
                        1
                    }
                }
            runCurrent()
            assertTrue(started.isCompleted)
            val waiter = async { flight.run("mac") { error("should not run") } }
            runCurrent()

            leader.cancel()
            runCurrent()
            val waiterFailure = runCatching { waiter.await() }.exceptionOrNull()
            assertTrue(waiterFailure is CancellationException)

            assertEquals(
                9,
                flight.run("mac") {
                    executions++
                    9
                },
            )
            assertEquals(2, executions)
        }

    @Test
    fun `cancelled leader cleanup removes entry even when lock is contended`() =
        runTest {
            val lock = Mutex()
            val flight = SingleFlight<String, Int>(lock)
            val started = CompletableDeferred<Unit>()
            val never = CompletableDeferred<Unit>()
            val lockHeld = CompletableDeferred<Unit>()
            val releaseLock = CompletableDeferred<Unit>()

            val leader =
                async {
                    flight.run("mac") {
                        started.complete(Unit)
                        never.await()
                        1
                    }
                }
            runCurrent()
            assertTrue(started.isCompleted)

            val holder =
                async {
                    lock.withLock {
                        lockHeld.complete(Unit)
                        releaseLock.await()
                    }
                }
            runCurrent()
            assertTrue(lockHeld.isCompleted)

            leader.cancel()
            runCurrent()
            releaseLock.complete(Unit)
            runCurrent()
            holder.await()
            runCurrent()

            assertEquals(
                9,
                flight.run("mac") {
                    9
                },
            )
        }
}
