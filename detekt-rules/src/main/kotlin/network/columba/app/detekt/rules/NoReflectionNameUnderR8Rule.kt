package network.columba.app.detekt.rules

import io.gitlab.arturbosch.detekt.api.CodeSmell
import io.gitlab.arturbosch.detekt.api.Config
import io.gitlab.arturbosch.detekt.api.Debt
import io.gitlab.arturbosch.detekt.api.Entity
import io.gitlab.arturbosch.detekt.api.Issue
import io.gitlab.arturbosch.detekt.api.Rule
import io.gitlab.arturbosch.detekt.api.Severity
import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import org.jetbrains.kotlin.psi.KtBinaryExpression
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression
import org.jetbrains.kotlin.psi.KtQualifiedExpression
import org.jetbrains.kotlin.psi.KtSafeQualifiedExpression
import org.jetbrains.kotlin.psi.KtStringTemplateEntry
import org.jetbrains.kotlin.psi.KtStringTemplateExpression
import org.jetbrains.kotlin.psi.KtValueArgument

/**
 * Flags reflection-derived names that are consumed as program values in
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
 *    `-keepclassmembers` rules in app/proguard-rules.pro; the release-DEX gate
 *    `scripts/assert_bridges_kept.py --profile kotlin` now proves R8 honors
 *    them on every CI run.
 * 2. `NativeRnsBackendImpl.getCallState` / `PythonRnsTelephony.getCallState`
 *    assigned `callState::class.simpleName?.lowercase()` straight into a
 *    semantic status value — the minified APK emitted obfuscated names
 *    instead of the expected state strings. The fix is an explicit mapping
 *    (`CallState.toVoiceStatus()`).
 *
 * The only exception is a *diagnostic message template*: a string template
 * whose value is handed to a logging call (`Log.d/e/i/w/v/wtf`, `error(...)`,
 * `println(...)`, a `log`/`debug`/`warn`/… call). There the name is display
 * text and R8 degradation is cosmetic. The exception is deliberately narrow:
 *
 * - a template whose result is assigned, returned, or compared — for example
 *   `val status = "${x::class.simpleName}".lowercase()` — is a semantic value
 *   and is still flagged;
 * - member lookups (`getDeclaredField(...)`, `getField(...)`) are flagged
 *   everywhere, template included: a field R8 stripped makes the lookup throw
 *   `NoSuchFieldException` no matter which message it was interpolated into.
 *
 * When a flagged expression is genuinely load-bearing, map it explicitly; when
 * it is a cosmetic message fallback the narrow exception does not cover, mark
 * it with `@Suppress("NoReflectionNameUnderR8")` and a justification comment.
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
            "Reflection-derived names consumed as program values are unstable under R8 " +
                "minification — classes/members get renamed or stripped.",
        debt = Debt.FIVE_MINS,
    )

    private val nameProperties = setOf("simpleName", "canonicalName")

    /** Look up class members by name; R8 renaming/stripping makes them throw at runtime. */
    private val fieldLookups = setOf("getDeclaredField", "getField")

    /** Return a class/member name — cosmetic like the property selectors above. */
    private val nameMethods = setOf("getSimpleName")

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
        if (callee in fieldLookups) {
            // Never excused as cosmetic text: a stripped field makes the lookup throw.
            reportMemberLookup(expression, callee)
            return
        }
        if (callee in nameMethods && !isDiagnosticMessageTemplate(expression)) {
            reportMemberLookup(expression, callee)
        }
    }

    private fun checkNameSelector(expression: KtQualifiedExpression) {
        if (!isProductionSource(expression.containingKtFile.virtualFilePath)) return
        val selector = expression.selectorExpression ?: return
        val name = selector.text
        if (name !in nameProperties) return
        if (isDiagnosticMessageTemplate(selector)) return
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

    private fun reportMemberLookup(expression: KtCallExpression, callee: String) {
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

    /**
     * True when [element] sits inside a string template whose value is handed to a
     * diagnostic call — the cosmetic case this rule allows. Names in any other
     * template (assigned, returned, compared) or used directly are semantic values
     * and are flagged.
     */
    private fun isDiagnosticMessageTemplate(element: PsiElement): Boolean {
        val template = enclosingStringTemplate(element) ?: return false
        return isMessageArgument(template)
    }

    private fun enclosingStringTemplate(element: PsiElement): KtStringTemplateExpression? {
        var current = element.parent
        while (current != null) {
            if (current is KtStringTemplateExpression) return current
            current = current.parent
        }
        return null
    }

    /**
     * True when [template]'s value reaches a diagnostic call's argument list,
     * walking qualified expressions (`"$tpl".lowercase()`), string concatenation
     * (`"a " + tpl`), and nested template entries on the way. The first parent
     * that consumes the value rather than carrying the text onward — a comparison,
     * a property or function initializer, a return — stops the walk and this
     * returns false.
     */
    private fun isMessageArgument(template: KtStringTemplateExpression): Boolean {
        var node: PsiElement = template
        while (true) {
            val parent = node.parent ?: return false
            if (parent is KtValueArgument) {
                val call = parent.parent?.parent as? KtCallExpression ?: return false
                return isDiagnosticCall(call)
            }
            if (!isPassThrough(parent)) return false
            node = parent
        }
    }

    /**
     * Walking from an inner expression up to [parent] keeps the string in the same
     * "handed onward" role: qualified expressions (`"$tpl".lowercase()`), string
     * concatenation (`"a " + $tpl`), and template entries all carry the text
     * forward toward an enclosing call. Anything else — a comparison
     * (`"$tpl" == "foo"`), a property or function initializer, a return — consumes
     * it as a value, so the walk stops and the name is flagged.
     */
    private fun isPassThrough(parent: PsiElement): Boolean =
        parent is KtQualifiedExpression ||
            (parent is KtBinaryExpression && parent.operationReference.text == "+") ||
            parent is KtStringTemplateEntry

    private fun isDiagnosticCall(call: KtCallExpression): Boolean {
        val callee = call.calleeExpression?.text ?: return false
        if (callee in CONSOLE_OR_THROW_CALLEES) return true
        if (callee in GENERIC_LOGGER_METHODS) return true
        // Log.d / android.util.Log.e — short level methods only count on a logger-ish receiver.
        if (callee in LOG_LEVEL_METHODS) {
            val receiver = (call.parent as? KtQualifiedExpression)?.receiverExpression?.text
            return receiver != null && receiver.substringAfterLast('.') in LOG_RECEIVERS
        }
        return false
    }

    private companion object {
        val CONSOLE_OR_THROW_CALLEES = setOf("println", "print", "error")
        val GENERIC_LOGGER_METHODS = setOf("log", "warn", "debug", "info", "trace", "message")
        val LOG_LEVEL_METHODS = setOf("d", "e", "i", "w", "v", "wtf")
        val LOG_RECEIVERS = setOf("Log", "LOG", "log", "logger", "Logger")
    }

    private fun isProductionSource(path: String): Boolean =
        !path.contains("/src/test") && !path.contains("/src/androidTest")
}