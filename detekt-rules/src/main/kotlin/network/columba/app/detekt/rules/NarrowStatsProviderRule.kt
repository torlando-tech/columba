package network.columba.app.detekt.rules

import io.gitlab.arturbosch.detekt.api.CodeSmell
import io.gitlab.arturbosch.detekt.api.Config
import io.gitlab.arturbosch.detekt.api.Debt
import io.gitlab.arturbosch.detekt.api.Entity
import io.gitlab.arturbosch.detekt.api.Issue
import io.gitlab.arturbosch.detekt.api.Rule
import io.gitlab.arturbosch.detekt.api.Severity
import network.columba.app.detekt.architecture.NarrowStatsProvider
import org.jetbrains.kotlin.psi.KtFile

class NarrowStatsProviderRule(config: Config = Config.empty) : Rule(config) {
    override val issue = Issue(
        "NarrowStatsProvider", Severity.Performance,
        "Presentation code must use narrow provider stats/availability calls, not full diagnostics.",
        Debt.TWENTY_MINS,
    )

    override fun visitKtFile(file: KtFile) {
        NarrowStatsProvider.inspect(file).forEach { site ->
            site.violation?.let { report(CodeSmell(issue, Entity.from(site.element), it)) }
        }
    }
}
