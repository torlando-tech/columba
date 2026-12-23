package network.columba.app.detekt.rules

import io.gitlab.arturbosch.detekt.api.CodeSmell
import io.gitlab.arturbosch.detekt.api.Config
import io.gitlab.arturbosch.detekt.api.Debt
import io.gitlab.arturbosch.detekt.api.Entity
import io.gitlab.arturbosch.detekt.api.Issue
import io.gitlab.arturbosch.detekt.api.Rule
import io.gitlab.arturbosch.detekt.api.Severity
import network.columba.app.detekt.architecture.RecurringDeadlineBoundary
import org.jetbrains.kotlin.psi.KtFile

class RecurringDeadlineBoundaryRule(config: Config = Config.empty) : Rule(config) {
    override val issue = Issue(
        "RecurringDeadlineBoundary",
        Severity.Performance,
        "Recurring waits must use a tested scheduling abstraction or prove a positive wait bound.",
        Debt.TWENTY_MINS,
    )

    override fun visitKtFile(file: KtFile) {
        RecurringDeadlineBoundary.inspect(file).forEach { site ->
            site.violation?.let { report(CodeSmell(issue, Entity.from(site.element), it)) }
        }
    }
}
