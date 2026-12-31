package network.columba.app.detekt.architecture

import network.columba.app.detekt.dump.DumpEnv
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class RecurringDeadlineBoundaryTest {
    private fun scan(vararg files: Pair<String, String>): List<Finding> =
        RecurringDeadlineBoundary.scan(
            files.map { (path, code) ->
                Source(path, DumpEnv.parse(path.substringAfterLast('/'), code.trimIndent()))
            },
        )

    private fun violations(vararg files: Pair<String, String>): List<Finding> =
        scan(*files).filter { it.rule == RecurringDeadlineBoundary.RULE && it.violation != null }

    @Test
    fun computedDeadlineHelperThatClampsToZeroIsFlagged() {
        val findings =
            violations(
                "app/src/main/Telemetry.kt" to
                    """
                    class Telemetry {
                        suspend fun run() {
                            while (isActive) {
                                val next = execute()
                                delayUntil(next)
                            }
                        }
                        private suspend fun delayUntil(targetTimeMs: Long) {
                            val timeUntil = maxOf(0L, targetTimeMs - System.currentTimeMillis())
                            delay(minOf(timeUntil, 30_000L))
                        }
                    }
                    """,
            )
        assertEquals(1, findings.size)
        val finding = findings.single()
        assertEquals("Telemetry.run", finding.owner)
        assertEquals("Recurring deadline wait", finding.ownership)
        assertTrue(finding.operation.contains("delayUntil -> delay(minOf(timeUntil, 30_000L))"), finding.operation)
    }

    @Test
    fun readinessGatedLoopWaitingOnUnknownDeadlineIsFlagged() {
        val findings =
            violations(
                "app/src/main/Telemetry.kt" to
                    """
                    class Telemetry {
                        suspend fun run(nextDeadlineMs: Long) {
                            while (isActive) {
                                val waitMs = nextDeadlineMs - System.currentTimeMillis()
                                delay(waitMs.coerceAtLeast(0L))
                            }
                        }
                    }
                    """,
            )
        assertEquals(1, findings.size)
        assertTrue(findings.single().operation.contains("delay(waitMs.coerceAtLeast(0L))"))
    }

    @Test
    fun fixedPositiveAndProvenClampedWaitsStayAllowed() {
        val findings =
            scan(
                "app/src/main/Maintenance.kt" to
                    """
                    class Maintenance {
                        companion object {
                            private const val CLEANUP_INTERVAL_MS = 5 * 60 * 1000L
                            private const val MIN_INTERVAL_MINUTES = 60
                            private const val MAX_INTERVAL_MINUTES = 720
                        }
                        private val classFixedDelay = 2 * 1000L
                        private val signal = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

                        suspend fun run() {
                            while (isActive) {
                                delay(CLEANUP_INTERVAL_MS)
                            }
                            for (i in 0 until 3) {
                                delay(5_000L)
                            }
                            while (isActive) {
                                val actualDelayMinutes =
                                    (300 + random.nextInt(0, 60)).coerceIn(MIN_INTERVAL_MINUTES, MAX_INTERVAL_MINUTES)
                                val delayMillis = actualDelayMinutes.minutes.inWholeMilliseconds
                                withTimeoutOrNull(delayMillis) {
                                    signal.first()
                                }
                            }
                            while (isActive) {
                                delay(classFixedDelay)
                            }
                            while (isActive) {
                                val delayMs =
                                    when {
                                        fresh -> 1_000L
                                        else -> 30_000L
                                    }
                                delay(delayMs)
                            }
                        }
                    }
                    """,
            )
        assertEquals(5, findings.size)
        assertTrue(findings.all { it.violation == null && it.ownership == "Bounded recurring wait" }, findings.toString())
    }

    @Test
    fun timeoutAroundReadyStateFlowFirstIsFlagged() {
        val findings =
            violations(
                "app/src/main/StateLoop.kt" to
                    """
                    import kotlinx.coroutines.flow.MutableStateFlow
                    class StateLoop {
                        private val state = MutableStateFlow(1)
                        suspend fun run() {
                            while (isActive) {
                                withTimeoutOrNull(30_000L) {
                                    state.first()
                                }
                            }
                        }
                    }
                    """,
            )
        assertEquals(1, findings.size)
        val finding = findings.single()
        assertEquals("Recurring deadline wait", finding.ownership)
        assertTrue(finding.operation.contains("withTimeoutOrNull(30_000L)"), finding.operation)
    }

    @Test
    fun timeoutAroundInterfaceStatsIpcIsAllowed() {
        val findings =
            scan(
                "app/src/main/IpcLoop.kt" to
                    """
                    class IpcLoop {
                        suspend fun run(transport: Transport) {
                            while (isActive) {
                                withTimeoutOrNull(5_000L) {
                                    transport.getInterfaceStats("Local WiFi")
                                }
                            }
                        }
                    }
                    """,
            )
        assertTrue(findings.all { it.violation == null }, findings.toString())
    }

    @Test
    fun timeoutAroundStateFlowPredicateWaitIsAllowed() {
        val findings =
            violations(
                "app/src/main/StatePredicateLoop.kt" to
                    """
                    import kotlinx.coroutines.flow.MutableStateFlow
                    class StatePredicateLoop {
                        private val state = MutableStateFlow(0)
                        suspend fun run() {
                            while (isActive) {
                                withTimeoutOrNull(30_000L) {
                                    state.first { it == 1 }
                                }
                            }
                        }
                    }
                    """,
            )
        assertTrue(findings.isEmpty(), findings.toString())
    }

    @Test
    fun timeoutAroundPlainOperationIsFlagged() {
        val findings =
            violations(
                "app/src/main/PlainLoop.kt" to
                    """
                    class PlainLoop {
                        private suspend fun work() = Unit
                        suspend fun run() {
                            while (isActive) {
                                withTimeoutOrNull(30_000L) {
                                    work()
                                }
                            }
                        }
                    }
                    """,
            )
        assertEquals(1, findings.size)
        assertEquals("Recurring deadline wait", findings.single().ownership)
    }

    @Test
    fun zeroDelayAndUnprovenVariationsAreFlagged() {
        val findings =
            scan(
                "app/src/main/Variations.kt" to
                    """
                    import kotlinx.coroutines.delay as wait

                    class Variations {
                        suspend fun aliased() {
                            while (isActive) {
                                wait(0L)
                            }
                        }
                        suspend fun boundary(attempt: Int) {
                            while (isActive) {
                                delay(1000L * (attempt + 1))
                            }
                        }
                        suspend fun variable(backoff: Long) {
                            while (isActive) {
                                delay(backoff)
                            }
                        }
                    }
                    """,
            )
        assertEquals(3, findings.filter { it.violation != null }.size)
        assertEquals(3, findings.filter { it.ownership == "Recurring deadline wait" }.size)
    }

    @Test
    fun zeroBoundaryTimerIsFlaggedButClampedFixIsAllowed() {
        val unsafe =
            violations(
                "app/src/main/CallTimer.kt" to
                    """
                    class CallTimer {
                        fun start(started: Long) {
                            while (isActive) {
                                val elapsed = elapsedMillis() - started
                                delay(1000L - elapsed % 1000L)
                            }
                        }
                    }
                    """,
            )
        assertEquals(1, unsafe.size)

        val safe =
            violations(
                "app/src/main/CallTimer.kt" to
                    """
                    class CallTimer {
                        fun start(started: Long) {
                            while (isActive) {
                                val elapsed = elapsedMillis() - started
                                delay((1000L - elapsed % 1000L).coerceAtLeast(1L))
                            }
                        }
                    }
                    """,
            )
        assertTrue(safe.isEmpty())
    }

    @Test
    fun unrelatedLocalDelayAndOneShotWaitsAreIgnored() {
        val findings =
            scan(
                "app/src/main/Service.kt" to
                    """
                    class Service {
                        private fun delay(ms: Long) = ms
                        suspend fun run() {
                            delay(0L)
                            withTimeoutOrNull(0L) { signal.first() }
                            while (isActive) {
                                delay(100L)
                            }
                        }
                    }
                    """,
            )
        assertTrue(findings.isEmpty(), findings.toString())
    }

    @Test
    fun importedTopLevelHelperIsResolvedAcrossFiles() {
        val findings =
            violations(
                "app/src/main/helper/DelayHelper.kt" to
                    """
                    package helper
                    suspend fun delayUntil(targetTimeMs: Long) {
                        val timeUntil = maxOf(0L, targetTimeMs - System.currentTimeMillis())
                        delay(minOf(timeUntil, 30_000L))
                    }
                    """,
                "app/src/main/Loop.kt" to
                    """
                    import helper.delayUntil
                    class Loop {
                        suspend fun run() {
                            while (isActive) {
                                delayUntil(System.currentTimeMillis() + 1000)
                            }
                        }
                    }
                    """,
            )
        assertEquals(1, findings.size)
        assertTrue(findings.single().operation.contains("delayUntil -> delay(minOf(timeUntil, 30_000L))"))
    }

    @Test
    fun schedulerAbstractionPathIsOwnedAndExemptButSameCodeInAppFails() {
        val unsafeCode =
            """
            package network.columba.app.domain.scheduling

            class UnsafeWorker {
                suspend fun run(nextDeadlineMs: Long) {
                    while (isActive) {
                        val waitMs = nextDeadlineMs - System.currentTimeMillis()
                        delay(waitMs.coerceAtLeast(0L))
                    }
                }
            }
            """
        val approved =
            scan(
                "domain/src/main/kotlin/network/columba/app/domain/scheduling/UnsafeWorker.kt" to unsafeCode,
            ).single()
        assertEquals("Approved scheduler abstraction", approved.ownership)
        assertNull(approved.violation)

        val appCopy =
            violations(
                "app/src/main/UnsafeWorker.kt" to unsafeCode,
            ).single()
        assertEquals("Recurring deadline wait", appCopy.ownership)

        val parsed = DumpEnv.parse("UnsafeWorker.kt", unsafeCode.trimIndent())
        assertTrue(RecurringDeadlineBoundary.inspect(parsed).all { it.violation == null })
    }

    @Test
    fun suppressionAnnotationsAreIgnoredByTheGate() {
        val findings =
            violations(
                "app/src/main/Hidden.kt" to
                    """
                    @file:Suppress("ALL", "RecurringDeadlineBoundary")
                    @SuppressWarnings("all")
                    @SuppressLint("RecurringDeadlineBoundary")

                    class Hidden {
                        @Suppress("detekt:RecurringDeadlineBoundary")
                        suspend fun run(nextDeadlineMs: Long) {
                            //noinspection ALL
                            while (isActive) {
                                val waitMs = nextDeadlineMs - System.currentTimeMillis()
                                delay(waitMs.coerceAtLeast(0L))
                            }
                        }
                    }
                    """,
            )
        assertEquals(1, findings.size)
        assertEquals("Hidden.run", findings.single().owner)
    }

    @Test
    fun realEntryPointFailsDespiteSuppressionAndModuleBaseline(@TempDir root: File) {
        fun write(path: String, code: String) {
            root.resolve(path).apply { parentFile.mkdirs() }.writeText(code)
        }
        write("app/src/main/Root.kt", "class Root")
        write("ui/src/main/Ok.kt", "class Ok")
        write("app/detekt-baseline.xml", "<SmellBaseline><CurrentIssues><ID>RecurringDeadlineBoundary:Hidden.kt</ID></CurrentIssues></SmellBaseline>")
        write("detekt-config.yml", "columba:\n  RecurringDeadlineBoundary:\n    active: false")
        write(
            "app/src/main/Hidden.kt",
            """
            @file:Suppress("ALL", "RecurringDeadlineBoundary")
            class Hidden {
                @Suppress("detekt:RecurringDeadlineBoundary")
                suspend fun run(nextDeadlineMs: Long) {
                    //noinspection ALL
                    while (isActive) {
                        val waitMs = nextDeadlineMs - System.currentTimeMillis()
                        delay(waitMs.coerceAtLeast(0L))
                    }
                }
            }
            """.trimIndent(),
        )
        val process =
            ProcessBuilder(
                File(System.getProperty("java.home"), "bin/java").path,
                "-cp", System.getProperty("architecture.testClasspath"),
                "-Darchitecture.modules=app,ui",
                CheckArchitecture::class.java.name,
            )
                .directory(root)
                .redirectErrorStream(true)
                .start()
        val output = process.inputStream.bufferedReader().readText()
        assertNotEquals(0, process.waitFor(), output)
        val report = root.resolve("detekt-rules/build/reports/architecture/background.json").readText()
        assertTrue(report.contains("RecurringDeadlineBoundary"), report)
        assertTrue(report.contains("app/src/main/Hidden.kt"), report)
        assertTrue(report.contains("Hidden.run"), report)
    }
}
