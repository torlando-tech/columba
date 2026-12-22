package network.columba.app.detekt.architecture

import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.*
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType
import org.jetbrains.kotlin.psi.psiUtil.parents
import java.io.File

/**
 * Full-source, pre-suppression check for reflection-derived names consumed in
 * production code. R8 renames classes and members in minified builds, so
 * `simpleName`/`canonicalName` selectors and `getSimpleName`, `getDeclaredField`,
 * `getField` calls are unstable unless they sit in a recognized context:
 *
 * - a diagnostic message template handed to a logging/error/println call
 * - the exact cosmetic `message ?: <reflection-name>` `fallbackLabel` helper shape
 * - `NativeRnsBackendImpl.privateFieldValue`, whose field-name call sites must
 *   match `REFLECTION_FIELD_KEEPS` in scripts/assert_bridges_kept.py (the release
 *   DEX verification entry)
 *
 * Detekt and the Architecture gate share [inspect]. The gate runs on raw PSI so
 * `@Suppress("NoReflectionNameUnderR8")`, detekt config, and baselines cannot
 * bypass it.
 */
internal object ReflectionNameUnderR8 {
    private const val RULE = "ReflectionNameUnderR8"
    private val nameProperties = setOf("simpleName", "canonicalName")
    private val fieldLookups = setOf("getDeclaredField", "getField")
    private val nameMethods = setOf("getSimpleName")
    private val consoleOrThrowCallees = setOf("println", "print", "error")
    private val loggerMethods = setOf("log", "warn", "debug", "info", "trace", "message")
    private val logLevelMethods = setOf("d", "e", "i", "w", "v", "wtf")
    private val logReceivers = setOf("Log", "LOG", "log", "logger", "Logger")
    private val fieldLiteral = Regex("\"[A-Za-z_][A-Za-z0-9_]*\"")

    private fun isProduction(path: String): Boolean =
        !path.contains("/src/test") && !path.contains("/src/androidTest")

    /**
     * Reads the field-name lists from REFLECTION_FIELD_KEEPS in the release gate
     * script. The script is the single release verification record; missing or
     * malformed entries return empty so the gate fails closed.
     */
    fun releaseVerifiedFieldNames(root: File): Set<String> {
        val script = root.resolve("scripts/assert_bridges_kept.py")
        if (!script.isFile) return emptySet()
        val block =
            Regex("REFLECTION_FIELD_KEEPS\\s*=\\s*\\{(.*?)\\n\\}", RegexOption.DOT_MATCHES_ALL)
                .find(script.readText())?.groupValues?.get(1) ?: return emptySet()
        return Regex("\"([^\"]+)\"\\s*:\\s*\\[([^\\]]*)\\]", RegexOption.DOT_MATCHES_ALL)
            .findAll(block)
            .flatMap { entry ->
                Regex("\"([^\"]+)\"").findAll(entry.groupValues[2]).map { it.groupValues[1] }
            }
            .toSet()
    }

    fun scan(sources: List<Source>, verifiedFieldNames: Set<String>): List<Finding> =
        sources.flatMap { source ->
            inspect(source.file, verifiedFieldNames, source.path).map { site ->
                val line = source.file.viewProvider.document!!.getLineNumber(site.element.textOffset) + 1
                val scope =
                    site.element.parents.filterIsInstance<KtNamedDeclaration>()
                        .filter { it is KtClassOrObject || it is KtNamedFunction || it is KtProperty }
                        .mapNotNull { it.name }
                        .toList()
                        .asReversed()
                        .joinToString(".")
                Finding(source.path, line, scope, site.operation, site.ownership, site.violation, RULE)
            }
        }

    fun inspect(
        file: KtFile,
        verifiedFieldNames: Set<String>? = null,
        path: String? = null,
    ): List<Site> {
        val sourcePath = path ?: file.virtualFile?.path ?: file.name
        if (!isProduction(sourcePath)) return emptyList()
        val result = mutableListOf<Site>()
        var privateFieldProblem: String? = null
        var privateFieldsChecked = false
        fun privateFieldCallSites(): String? {
            if (!privateFieldsChecked) {
                privateFieldsChecked = true
                privateFieldProblem = privateFieldCallSiteProblem(file, verifiedFieldNames ?: emptySet())
            }
            return privateFieldProblem
        }

        for (call in file.collectDescendantsOfType<KtCallExpression>()) {
            val callee = call.calleeExpression?.text ?: continue
            if (callee in fieldLookups) {
                if (isVerifiedFieldProbeContext(call)) {
                    val problem = if (verifiedFieldNames == null) null else privateFieldCallSites()
                    val ownership =
                        if (problem == null) "release-verified-field-lookup" else "unverified-field-lookup"
                    result.add(Site(call, callee, ownership, problem))
                } else {
                    result.add(
                        Site(call, callee, "reflection-lookup", memberLookupViolation(callee)),
                    )
                }
                continue
            }
            if (callee in nameMethods) {
                val ownership =
                    when {
                        isDiagnosticMessageTemplate(call) -> "diagnostic-message"
                        isCosmeticFallbackLabel(call) -> "cosmetic-fallback-label"
                        else -> "semantic-value"
                    }
                result.add(
                    Site(
                        call,
                        callee,
                        ownership,
                        if (ownership == "semantic-value") semanticViolation(callee) else null,
                    ),
                )
            }
        }

        val qualifiedExpressions =
            file.collectDescendantsOfType<KtDotQualifiedExpression>() +
                file.collectDescendantsOfType<KtSafeQualifiedExpression>()
        for (expression in qualifiedExpressions) {
            val selector = expression.selectorExpression ?: continue
            val name = selector.text
            if (name !in nameProperties) continue
            val ownership =
                when {
                    isDiagnosticMessageTemplate(selector) -> "diagnostic-message"
                    isCosmeticFallbackLabel(selector) -> "cosmetic-fallback-label"
                    else -> "semantic-value"
                }
            result.add(
                Site(
                    expression,
                    name,
                    ownership,
                    if (ownership == "semantic-value") semanticViolation(name) else null,
                ),
            )
        }
        return result
    }

    private fun isVerifiedFieldProbeContext(call: KtCallExpression): Boolean {
        val function = call.parents.filterIsInstance<KtNamedFunction>().firstOrNull() ?: return false
        val klass = call.parents.filterIsInstance<KtClassOrObject>().firstOrNull() ?: return false
        return function.name == "privateFieldValue" &&
            function.hasModifier(KtTokens.PRIVATE_KEYWORD) &&
            klass.name == "NativeRnsBackendImpl" &&
            call.containingKtFile.packageFqName.asString() == "network.columba.app.rns.backend.kt"
    }

    /**
     * Every literal field name passed to privateFieldValue must be listed in the
     * release verification record. Dynamic or unlisted names fail closed.
     */
    private fun privateFieldCallSiteProblem(file: KtFile, verified: Set<String>): String? {
        val calls =
            file.collectDescendantsOfType<KtCallExpression>()
                .filter { it.calleeExpression?.text == "privateFieldValue" }
        if (calls.isEmpty()) {
            return "NativeRnsBackendImpl.privateFieldValue has no field-name call sites to match REFLECTION_FIELD_KEEPS."
        }
        val problems = mutableListOf<String>()
        for (call in calls) {
            val argument = call.valueArguments.getOrNull(1)?.getArgumentExpression()
            val text = argument?.text ?: "<missing>"
            if (!fieldLiteral.matches(text)) {
                problems += text
                continue
            }
            val field = text.substring(1, text.length - 1)
            if (field !in verified) problems += text
        }
        if (problems.isEmpty()) return null
        return "Field-name call sites ${problems.joinToString()} passed to NativeRnsBackendImpl.privateFieldValue " +
            "are not release-verified in REFLECTION_FIELD_KEEPS (scripts/assert_bridges_kept.py). " +
            "Add every reflected field there and keep it in app/proguard-rules.pro."
    }

    private fun semanticViolation(op: String): String =
        "`$op` is a reflection-derived name — R8 renames classes/members in minified builds, " +
            "so it is not a stable value. Interpolating it into a log/error message template is fine; " +
            "for a semantic value map it explicitly (e.g. CallState.toVoiceStatus())."

    private fun memberLookupViolation(callee: String): String =
        "`$callee` looks members up by name — R8 renames/strips members in minified builds, " +
            "so the lookup breaks at runtime. Keep the member name (-keepclassmembers, " +
            "see app/proguard-rules.pro) and list it in REFLECTION_FIELD_KEEPS " +
            "(scripts/assert_bridges_kept.py); the architecture gate requires every " +
            "field-name call site to match that release verification entry."

    /**
     * True only for the exact cosmetic helper shape
     * `private fun Throwable.fallbackLabel(): String = message ?: <reflection name>`.
     * A transformed expression (e.g. `.lowercase()`) or any other helper name is
     * semantic use and stays flagged.
     */
    private fun isCosmeticFallbackLabel(element: PsiElement): Boolean {
        val function = element.parents.filterIsInstance<KtNamedFunction>().firstOrNull() ?: return false
        if (function.name != "fallbackLabel" || function.isLocal) return false
        val body = function.bodyExpression as? KtBinaryExpression ?: return false
        if (body.operationReference.text != "?:" || body.left?.text != "message") return false
        val container = element.parent as? KtQualifiedExpression ?: element
        return container == body.right
    }

    /**
     * True when [element] sits inside a string template whose value is handed to a
     * diagnostic call. Names in assigned/returned/compared templates are semantic
     * values and stay flagged.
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

    private fun isPassThrough(parent: PsiElement): Boolean =
        (parent is KtBinaryExpression && parent.operationReference.text == "+") ||
            parent is KtStringTemplateEntry

    private fun isDiagnosticCall(call: KtCallExpression): Boolean {
        val callee = call.calleeExpression?.text ?: return false
        if (callee in consoleOrThrowCallees) return true
        if (callee in loggerMethods) return true
        if (callee in logLevelMethods) {
            val receiver = (call.parent as? KtQualifiedExpression)?.receiverExpression?.text
            return receiver != null && receiver.substringAfterLast('.') in logReceivers
        }
        return false
    }
}
