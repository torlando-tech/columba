package network.columba.app.detekt.rules

import io.gitlab.arturbosch.detekt.core.config.YamlConfig
import io.gitlab.arturbosch.detekt.test.lint
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

class RecurringDeadlineBoundaryConfiguredPathTest {
    @Test
    fun `repository detekt config activates RecurringDeadlineBoundary`() {
        val root = File(checkNotNull(System.getProperty("repository.root")))
        val config = YamlConfig.load(root.resolve("detekt-config.yml").toPath())
        val ruleSet = ColumbaRuleSetProvider().instance(config.subConfig("columba"))
        val rule = ruleSet.rules.filterIsInstance<RecurringDeadlineBoundaryRule>().single()
        assertTrue(rule.active, "columba.RecurringDeadlineBoundary.active must enable the registered rule")

        val unsafe =
            rule.lint(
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
        assertEquals(1, unsafe.size)
        assertEquals("RecurringDeadlineBoundary", unsafe.single().id)

        val safe =
            rule.lint(
                """
                class Telemetry {
                    suspend fun run() {
                        while (isActive) {
                            delay(30_000L)
                        }
                    }
                }
                """,
            )
        assertTrue(safe.isEmpty(), safe.toString())

        val approvedDomain =
            rule.lint(
                """
                package network.columba.app.domain.scheduling
                class Worker {
                    suspend fun run(nextDeadlineMs: Long) {
                        while (isActive) {
                            val waitMs = nextDeadlineMs - System.currentTimeMillis()
                            delay(waitMs.coerceAtLeast(0L))
                        }
                    }
                }
                """,
            )
        assertTrue(approvedDomain.isEmpty(), approvedDomain.toString())
    }
}
