package network.columba.app.detekt.rules

import io.gitlab.arturbosch.detekt.api.CodeSmell
import io.gitlab.arturbosch.detekt.api.Config
import io.gitlab.arturbosch.detekt.api.Debt
import io.gitlab.arturbosch.detekt.api.Entity
import io.gitlab.arturbosch.detekt.api.Issue
import io.gitlab.arturbosch.detekt.api.Rule
import io.gitlab.arturbosch.detekt.api.Severity
import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression
import org.jetbrains.kotlin.psi.KtQualifiedExpression
import org.jetbrains.kotlin.psi.KtSafeQualifiedExpression
import org.jetbrains.kotlin.psi.KtStringTemplateExpression

/**
 * Flags reflection-derived names consumed outside message templates in
 * production code:
 *
 * - property selectors `simpleName` / `canonicalName` (`x::class.simpleName`,
 *   `x::class.java.canonicalName`, …)
 * - calls to `getSimpleName()`, `getDeclaredField(...)`, `getField(...)`
 *
 * R8 renames classes and members in minified builds, so these names are not
 * stable program values. PR #1620's review surfaced both failure modes in
 * shipping code:
 *
 * 1. `NativeRnsBackendImpl` probed private LXMF-kt fields through
 *    `getDeclaredField` while minification renamed/stripped them — fixed with
 *    `-keepclassmembers` rules in app/proguard-rules.pro; the mapping gate
 *    `scripts/assert_bridges_kept.py --profile kotlin` now proves R8 honors
 *    them on every CI run.
 * 2. `NativeRnsBackendImpl.getCallState` / `PythonRnsTelephony.getCallState`
 *    assigned `callState::class.simpleName?.lowercase()` straight into a
 *    semantic status value — the minified APK emitted obfuscated names
 *    instead of the expected state strings. The fix is an explicit mapping
 *    (`CallState.toVoiceStatus()`).
 *
 * Names interpolated into log/error message templates are allowed: there they
 * are diagnostic text and R8 degradation is cosmetic. When a flagged
 * expression is genuinely load-bearing, map it explicitly; when it is a
 * cosmetic message fallback, mark it with `@Suppress("NoReflectionNameUnderR8")`
 * and a justification comment.
 *
 * Test sources are skipped (paths containing `/src/test` or `/src/androidTest`,
 * covering variant-qualified sets like `src/testSentry`); flavor source sets
 * such as `src/kotlinBackend/` are production code and are scanned.
 */
class NoReflectionNameUnderR8Rule(config: Config = Config.empty) : Rule(config) {

    override val issue = Issue(
        id = "NoReflectionNameUnderR8",
        severity = Severity.Defect,
        description =
            "Reflection-derived names read outside message templates are unstable under R8 " +
                "minification — classes/members get renamed or stripped.",
        debt = Debt.FIVE_MINS,
    )

    private val nameProperties = setOf("simpleName", "canonicalName")
    private val memberLookups = setOf("getSimpleName", "getDeclaredField", "getField")

    override fun visitDotQualifiedExpression(expression: KtDotQualifiedExpression) {
        super.visitDotQualifiedExpression(expression)
        checkNameSelector(expression)
    }

    override fun visitSafeQualifiedExpression(expression: KtSafeQualifiedExpression) {
        super.visitSafeQualifiedExpression(expression)
        checkNameSelector(expression)
    }

    override fun visitCallExpression(expression: KtCallExpression) {
        super.visitCallExpression(expression)
        if (!isProductionSource(expression.containingKtFile.virtualFilePath)) return
        val callee = expression.calleeExpression?.text ?: return
        if (callee !in memberLookups) return
        if (isInsideStringTemplate(expression)) return
        report(
            CodeSmell(
                issue,
                Entity.from(expression),
                "`$callee` looks members up by name — R8 renames/strips members in minified " +
                    "builds, so the lookup breaks at runtime. Keep the member name " +
                    "(-keepclassmembers, see app/proguard-rules.pro; the gate is " +
                    "scripts/assert_bridges_kept.py --profile kotlin) or " +
                    "@Suppress(\"NoReflectionNameUnderR8\") with justification if cosmetic.",
            ),
        )
    }

    private fun checkNameSelector(expression: KtQualifiedExpression) {
        if (!isProductionSource(expression.containingKtFile.virtualFilePath)) return
        val selector = expression.selectorExpression ?: return
        val name = selector.text
        if (name !in nameProperties) return
        if (isInsideStringTemplate(selector)) return
        report(
            CodeSmell(
                issue,
                Entity.from(expression),
                "`$name` is a reflection-derived name — R8 renames classes/members in " +
                    "minified builds, so it is not a stable value. Interpolating it into a " +
                    "log/error message template is fine; for a semantic value map it " +
                    "explicitly (e.g. CallState.toVoiceStatus()), or " +
                    "@Suppress(\"NoReflectionNameUnderR8\") with justification if cosmetic.",
            ),
        )
    }

    private fun isInsideStringTemplate(element: PsiElement): Boolean {
        var current = element.parent
        while (current != null) {
            if (current is KtStringTemplateExpression) return true
            current = current.parent
        }
        return false
    }

    private fun isProductionSource(path: String): Boolean =
        !path.contains("/src/test") && !path.contains("/src/androidTest")
}