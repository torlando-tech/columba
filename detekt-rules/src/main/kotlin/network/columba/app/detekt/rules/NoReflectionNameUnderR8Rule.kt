package network.columba.app.detekt.rules

import io.gitlab.arturbosch.detekt.api.CodeSmell
import io.gitlab.arturbosch.detekt.api.Config
import io.gitlab.arturbosch.detekt.api.Debt
import io.gitlab.arturbosch.detekt.api.Entity
import io.gitlab.arturbosch.detekt.api.Issue
import io.gitlab.arturbosch.detekt.api.Rule
import io.gitlab.arturbosch.detekt.api.Severity
import network.columba.app.detekt.architecture.ReflectionNameUnderR8
import org.jetbrains.kotlin.psi.KtFile

/**
 * Fast-feedback Detekt wrapper around [ReflectionNameUnderR8].
 *
 * The authoritative enforcement is the raw-PSI architecture gate
 * (`:detekt-rules:checkBackgroundArchitecture`), which runs the same checker
 * before Detekt applies `@Suppress`, module baselines, or rule config.
 *
 * Reflection-derived names (`simpleName`/`canonicalName`/`qualifiedName`
 * selectors, `javaClass.name`, `getSimpleName`, `getDeclaredField`, `getField`,
 * `getDeclaredMethod`, `getMethod`) are unstable under R8. Allowed contexts are
 * shared with the architecture gate: diagnostic message templates (including
 * thrown exceptions), the exact cosmetic `fallbackLabel` helper shape, Android
 * framework `BluetoothDevice.createBond` lookups, `CrashReportManager` crash
 * metadata, and the release-verified `NativeRnsBackendImpl.privateFieldValue`
 * probe backed by `REFLECTION_FIELD_KEEPS` in scripts/assert_bridges_kept.py.
 *
 * Test sources are skipped; flavor source sets are production code.
 */
class NoReflectionNameUnderR8Rule(config: Config = Config.empty) : Rule(config) {

    override val issue = Issue(
        id = "NoReflectionNameUnderR8",
        severity = Severity.Defect,
        description =
            "Reflection-derived names consumed as program values are unstable under R8 " +
                "minification — classes/members get renamed or stripped.",
        debt = Debt.FIVE_MINS,
    )

    override fun visitKtFile(file: KtFile) {
        ReflectionNameUnderR8.inspect(file).forEach { site ->
            site.violation?.let { report(CodeSmell(issue, Entity.from(site.element), it)) }
        }
    }
}
