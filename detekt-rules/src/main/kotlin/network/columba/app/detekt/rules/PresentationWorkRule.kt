package network.columba.app.detekt.rules

import io.gitlab.arturbosch.detekt.api.*
import network.columba.app.detekt.architecture.PresentationWork
import org.jetbrains.kotlin.psi.KtFile

class PresentationWorkRule(config: Config = Config.empty) : Rule(config) {
    override val issue = Issue(
        "PresentationWork", Severity.Performance,
        "Avoid presentation work that continues after leaving the screen.", Debt.TWENTY_MINS,
    )

    override fun visitKtFile(file: KtFile) {
        PresentationWork.inspect(file).forEach { site ->
            site.violation?.let { report(CodeSmell(issue, Entity.from(site.element), it)) }
        }
    }
}
