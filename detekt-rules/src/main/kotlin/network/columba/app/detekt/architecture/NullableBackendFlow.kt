package network.columba.app.detekt.architecture

import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtElement
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtNamedDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtParameter
import org.jetbrains.kotlin.psi.KtParenthesizedExpression
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtQualifiedExpression
import org.jetbrains.kotlin.psi.KtTypeReference
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType
import org.jetbrains.kotlin.psi.psiUtil.parents

/**
 * UI-process proxies bind to a nullable backend StateFlow that emits
 * `null` on service disconnect. Calling `filterNotNull().flatMapLatest` skips
 * that null sentinel, leaving the previous provider subscription active and
 * letting pre-disconnect state leak across backend generations.
 *
 * Raw PSI scan; suppressions and aliases cannot hide the chain. Only chains
 * whose root variable is declared as a nullable [RnsBackend] flow are flagged,
 * so unrelated nullable event streams remain allowed.
 */
internal object NullableBackendFlow {
    const val RULE = "NullableBackendFlow"
    private const val OWNERSHIP = "Service-death/IPC recovery"
    private const val OPERATION = "filterNotNull().flatMapLatest"
    private const val VIOLATION =
        "Map null backend bindings to a default/reset flow or emptyFlow inside flatMapLatest so the previous provider subscription is cancelled; do not filter null out first."
    private val nullableBackendFlowType = Regex(
        "(?:MutableStateFlow|StateFlow|MutableSharedFlow|SharedFlow|Flow)<(?:[A-Za-z0-9_.]+\\.)?RnsBackend\\?>",
    )
    private val whitespace = Regex("\\s+")

    private fun isNullableBackendFlow(reference: KtTypeReference?): Boolean {
        val normalized = reference?.text?.replace(whitespace, "") ?: return false
        return nullableBackendFlowType.matches(normalized)
    }

    private fun bindingNames(sources: List<Source>): Set<String> {
        val names = mutableSetOf<String>()
        for (source in sources) {
            for (declaration in source.file.collectDescendantsOfType<KtNamedDeclaration>()) {
                val name = declaration.name ?: continue
                val type = when (declaration) {
                    is KtParameter -> declaration.typeReference
                    is KtProperty -> declaration.typeReference
                    else -> null
                }
                if (type != null && isNullableBackendFlow(type)) names.add(name)
            }
        }
        return names
    }

    private fun unwrapParentheses(expression: KtExpression): KtExpression {
        var current = expression
        while (current is KtParenthesizedExpression) {
            current = current.expression ?: break
        }
        return current
    }

    private fun containsFilterNotNull(expression: KtExpression): Boolean {
        var current = unwrapParentheses(expression)
        while (current is KtQualifiedExpression) {
            val call = current.selectorExpression as? KtCallExpression
            val callee = call?.calleeExpression as? KtNameReferenceExpression
            if (callee?.getReferencedName() == "filterNotNull") return true
            current = unwrapParentheses(current.receiverExpression)
        }
        return false
    }

    private fun rootVariableName(expression: KtExpression): String? {
        var current = unwrapParentheses(expression)
        while (true) {
            when (current) {
                is KtQualifiedExpression -> {
                    when (val selector = current.selectorExpression) {
                        is KtNameReferenceExpression -> return selector.getReferencedName()
                        is KtCallExpression -> {
                            current = unwrapParentheses(current.receiverExpression)
                        }
                        is KtQualifiedExpression -> current = selector
                        null -> return null
                        else -> current = unwrapParentheses(current.receiverExpression)
                    }
                }
                is KtNameReferenceExpression -> return current.getReferencedName()
                else -> return null
            }
        }
    }

    private fun owner(element: KtElement): String =
        element.parents.filterIsInstance<KtNamedDeclaration>()
            .filter { it is KtClassOrObject || it is KtNamedFunction || it is KtProperty }
            .mapNotNull { it.name }
            .toList()
            .asReversed()
            .joinToString(".")
            .ifEmpty { "review" }

    fun scan(sources: List<Source>): List<Finding> {
        val bindings = bindingNames(sources)
        if (bindings.isEmpty()) return emptyList()
        val results = mutableListOf<Finding>()
        for (source in sources) {
            for (call in source.file.collectDescendantsOfType<KtCallExpression>()) {
                val callee = call.calleeExpression as? KtNameReferenceExpression ?: continue
                if (callee.getReferencedName() != "flatMapLatest") continue
                val qualified = call.parent as? KtQualifiedExpression
                if (qualified?.selectorExpression != call) continue
                val receiver = qualified.receiverExpression
                if (!containsFilterNotNull(receiver)) continue
                val root = rootVariableName(receiver) ?: continue
                if (root !in bindings) continue
                val line = source.file.viewProvider.document!!.getLineNumber(call.textOffset) + 1
                results += Finding(
                    path = source.path,
                    line = line,
                    owner = owner(call),
                    operation = OPERATION,
                    ownership = OWNERSHIP,
                    violation = VIOLATION,
                    rule = RULE,
                )
            }
        }
        return results
    }
}
