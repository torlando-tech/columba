package network.columba.app.detekt.rules

import io.gitlab.arturbosch.detekt.core.config.YamlConfig
import io.gitlab.arturbosch.detekt.test.lint
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

class NarrowStatsProviderConfiguredPathTest {
    @Test
    fun `repository detekt config activates NarrowStatsProvider`() {
        val root = File(checkNotNull(System.getProperty("repository.root")))
        val config = YamlConfig.load(root.resolve("detekt-config.yml").toPath())
        val ruleSet = ColumbaRuleSetProvider().instance(config.subConfig("columba"))
        val rule = ruleSet.rules.filterIsInstance<NarrowStatsProviderRule>().single()
        assertTrue(rule.active, "columba.NarrowStatsProvider.active must enable the registered rule")

        val findings =
            rule.lint(
                """
                import network.columba.app.rns.api.RnsTransportAdmin
                class StatsPresenter(private val admin: RnsTransportAdmin) : ViewModel() {
                    fun debug() = admin.getDebugInfo()
                }
                """,
            )
        assertEquals(1, findings.size)
        assertEquals("NarrowStatsProvider", findings.single().id)
    }
}
