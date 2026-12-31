package network.columba.app.detekt.architecture

import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtBinaryExpression
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtConstantExpression
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression
import org.jetbrains.kotlin.psi.KtElement
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtForExpression
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtLoopExpression
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtNamedDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtParenthesizedExpression
import org.jetbrains.kotlin.psi.KtPrefixExpression
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtQualifiedExpression
import org.jetbrains.kotlin.psi.KtWhenExpression
import org.jetbrains.kotlin.psi.KtWhileExpression
import org.jetbrains.kotlin.psi.KtDoWhileExpression
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType
import org.jetbrains.kotlin.psi.psiUtil.parents

internal data class DeadlineSite(
    val element: KtElement,
    val operation: String,
    val ownership: String,
    val violation: String? = null,
)

private data class DeadlineWaitEvidence(
    val call: KtCallExpression,
    val kind: String,
    val argumentText: String,
    val positive: Boolean,
    val mustSuspend: Boolean,
    val viaHelper: String?,
)

/**
 * Finds recurring waits that can execute immediately without suspending (for example a
 * deadline-minus-now clamp to zero or an unbounded delay expression that can be zero).
 *
 * The tested scheduler abstraction in `:domain` owns raw computed deadline waits and is
 * exempt by module path. Fixed positive maintenance waits remain legal and are reported as
 * inventory-only candidates. Suppression annotations are ignored because the standalone
 * gate consumes raw PSI before Detekt filtering.
 */
internal object RecurringDeadlineBoundary {
    const val RULE = "RecurringDeadlineBoundary"

    private val waits = setOf("delay", "withTimeout", "withTimeoutOrNull")
    private val timeoutWaits = setOf("withTimeout", "withTimeoutOrNull")
    private val guaranteedSuspendCalls =
        setOf(
            "awaitCancellation",
            "collect",
            "collectLatest",
            "awaitChangeAfter",
            "suspendCancellableCoroutine",
            // Live IPC can remain pending until the timeout cancels it.
            "getInterfaceStats",
        )
    private val positiveSelectors = setOf("minutes", "inWholeMilliseconds", "millis", "toMillis")
    private val approvedPath =
        Regex("^domain/src/[^/]+/kotlin/network/columba/app/domain/scheduling/.*\\.kt$")
    private const val APPROVED_PACKAGE = "network.columba.app.domain.scheduling"
    private const val APPROVED_OWNERSHIP = "Approved scheduler abstraction"
    private const val BOUNDED_OWNERSHIP = "Bounded recurring wait"
    private const val RAW_OWNERSHIP = "Recurring deadline wait"
    private const val VIOLATION =
        "Recurring wait can reach zero or lacks a provable positive bound, or wraps a timeout around a block " +
            "that can return immediately. Use the tested scheduler abstraction in :domain scheduling " +
            "(RecurringDeadlineWorker/ExpiryDeadlineWorker) with explicit Stop, WaitForChange, positive Delay " +
            "and Execute-and-advance outcomes; fixed positive maintenance waits remain allowed. A timeout " +
            "block must contain a genuinely suspending wait (e.g. collect or first on a SharedFlow), not a " +
            "ready StateFlow.first() or plain operation."

    private fun KtElement.aliases() = containingKtFile.importDirectives.mapNotNull { directive ->
        val alias = directive.aliasName ?: return@mapNotNull null
        alias to (directive.importedFqName?.shortName()?.asString() ?: return@mapNotNull null)
    }.toMap()

    private fun KtCallExpression.receiverText(): String? =
        (parent as? KtQualifiedExpression)?.takeIf { it.selectorExpression == this }?.receiverExpression?.text

    private fun enclosingClass(element: KtElement): String? =
        element.parents.filterIsInstance<KtClassOrObject>().firstOrNull()?.name

    private fun propertyOwner(property: KtProperty): String? =
        property.parents.filterIsInstance<KtClassOrObject>()
            .mapNotNull { it.name }
            .firstOrNull { it != "Companion" }

    private fun callsIn(element: KtElement): List<KtCallExpression> =
        listOfNotNull(element as? KtCallExpression) + element.collectDescendantsOfType<KtCallExpression>()

    private class SourceIndex(sources: List<Source>) {
        private val functionsByName = mutableMapOf<String, MutableList<KtNamedFunction>>()
        private val functionsByFqName = mutableMapOf<String, KtNamedFunction>()
        private val constantsByName = mutableMapOf<String, MutableList<KtProperty>>()
        private val stableClassValuesByName = mutableMapOf<String, MutableList<KtProperty>>()

        init {
            sources.forEach { source ->
                source.file.collectDescendantsOfType<KtNamedFunction>().forEach { function ->
                    function.name?.let { functionsByName.getOrPut(it) { mutableListOf() } += function }
                    function.fqName?.asString()?.let { functionsByFqName[it] = function }
                }
                source.file.collectDescendantsOfType<KtProperty>().forEach { property ->
                    if (property.hasModifier(KtTokens.CONST_KEYWORD)) {
                        property.name?.let { constantsByName.getOrPut(it) { mutableListOf() } += property }
                    } else if (
                        !property.isVar &&
                        property.initializer != null &&
                        property.parents.filterIsInstance<KtClassOrObject>().any()
                    ) {
                        property.name?.let { stableClassValuesByName.getOrPut(it) { mutableListOf() } += property }
                    }
                }
            }
        }

        fun resolveHelper(call: KtCallExpression, aliases: Map<String, String>): KtNamedFunction? {
            val raw = call.calleeExpression?.text ?: return null
            val resolved = aliases[raw] ?: raw
            val file = call.containingKtFile
            val sameFile = functionsByName[resolved].orEmpty().filter { it.containingKtFile == file }
            val owner = enclosingClass(call)
            sameFile.firstOrNull { enclosingClass(it) == owner }?.let { return it }
            sameFile.firstOrNull { it.parents.filterIsInstance<KtClassOrObject>().none() }?.let { return it }

            val names = listOfNotNull(aliases[raw], raw).distinct()
            val packageName = file.packageFqName.asString()
            names.forEach { name ->
                functionsByFqName["$packageName.$name"]?.let { return it }
            }
            file.importDirectives.forEach { directive ->
                val path = directive.importedFqName?.asString() ?: return@forEach
                val aliasName = directive.aliasName
                val importedName = directive.importedName?.asString()
                if (directive.isAllUnder) {
                    names.forEach { name ->
                        functionsByFqName["$path.$name"]?.let { return it }
                    }
                } else {
                    val matchesAlias = aliasName == raw
                    val matchesImport = importedName == raw || importedName == aliases[raw]
                    if (matchesAlias || matchesImport) {
                        functionsByFqName[path]?.let { return it }
                    }
                }
            }
            return null
        }

        private fun resolveConstants(name: String, context: KtElement): List<KtProperty> {
            val all = constantsByName[name].orEmpty()
            if (all.isEmpty()) return emptyList()
            val file = context.containingKtFile
            val enclosingOwners =
                context.parents.filterIsInstance<KtClassOrObject>().mapNotNull { it.name }.toSet()
            val sameFile = all.filter { it.containingKtFile == file }
            val ownerMatches =
                sameFile.filter { property ->
                    propertyOwner(property)?.let { it in enclosingOwners } == true
                }
            if (ownerMatches.isNotEmpty()) return ownerMatches
            val topLevel = sameFile.filter { it.parents.filterIsInstance<KtClassOrObject>().none() }
            if (topLevel.isNotEmpty()) return topLevel
            return if (all.size == 1) all else emptyList()
        }

        private fun resolveStableClassValues(name: String, context: KtElement): List<KtProperty> {
            val all = stableClassValuesByName[name].orEmpty()
            if (all.isEmpty()) return emptyList()
            val file = context.containingKtFile
            val enclosingOwners =
                context.parents.filterIsInstance<KtClassOrObject>().mapNotNull { it.name }.toSet()
            val sameFile = all.filter { it.containingKtFile == file }
            val ownerMatches =
                sameFile.filter { property ->
                    propertyOwner(property)?.let { it in enclosingOwners } == true
                }
            if (ownerMatches.isNotEmpty()) return ownerMatches
            return if (all.size == 1) all else emptyList()
        }

        private fun localProperties(name: String, function: KtNamedFunction?): List<KtProperty> =
            function?.collectDescendantsOfType<KtProperty>()
                ?.filter { it.name == name }?.toList().orEmpty()

        private fun immutableProperties(
            name: String,
            expression: KtNameReferenceExpression,
            function: KtNamedFunction?,
        ): List<KtProperty> =
            localProperties(name, function)
                .ifEmpty { resolveConstants(name, expression) }
                .ifEmpty { resolveStableClassValues(name, expression) }

        private fun parseLongLiteral(expression: KtConstantExpression): Long? {
            val text = expression.text.replace("_", "").removeSuffix("L").removeSuffix("l")
            if (text.isEmpty() || text.any { !it.isDigit() && it != '-' && it != '+' }) return null
            return text.toLongOrNull()
        }

        private fun evalNumeric(
            expression: KtExpression?,
            function: KtNamedFunction?,
            seen: Set<KtProperty>,
        ): Long? {
            if (expression == null) return null
            return when (expression) {
                is KtConstantExpression -> parseLongLiteral(expression)

                is KtParenthesizedExpression -> evalNumeric(expression.expression, function, seen)

                is KtPrefixExpression -> {
                    val operand = evalNumeric(expression.baseExpression, function, seen) ?: return null
                    when (expression.operationToken) {
                        KtTokens.MINUS -> if (operand == Long.MIN_VALUE) null else -operand
                        KtTokens.PLUS -> operand
                        else -> null
                    }
                }

                is KtBinaryExpression -> {
                    val left = evalNumeric(expression.left, function, seen) ?: return null
                    val right = evalNumeric(expression.right, function, seen) ?: return null
                    try {
                        when (expression.operationToken) {
                            KtTokens.PLUS -> Math.addExact(left, right)
                            KtTokens.MINUS -> Math.subtractExact(left, right)
                            KtTokens.MUL -> Math.multiplyExact(left, right)
                            KtTokens.DIV -> if (right == 0L) null else left / right
                            else -> null
                        }
                    } catch (_: ArithmeticException) {
                        null
                    }
                }

                is KtNameReferenceExpression -> {
                    val name = expression.getReferencedName()
                    val property = immutableProperties(name, expression, function).singleOrNull() ?: return null
                    if (property.isVar || property in seen) return null
                    val initializer = property.initializer ?: return null
                    val nextFunction = if (property.parents.filterIsInstance<KtNamedFunction>().any()) function else null
                    return evalNumeric(initializer, nextFunction, seen + property)
                }

                else -> null
            }
        }

        private fun callIsPositive(
            call: KtCallExpression,
            function: KtNamedFunction?,
            seen: Set<KtProperty>,
        ): Boolean {
            val name = call.calleeExpression?.text ?: return false
            val arguments = call.valueArguments.mapNotNull { it.getArgumentExpression() }
            return when (name) {
                "maxOf" -> arguments.any { isPositive(it, function, seen) }
                "minOf" -> arguments.isNotEmpty() && arguments.all { isPositive(it, function, seen) }
                "coerceAtLeast" -> arguments.firstOrNull()?.let { isPositive(it, function, seen) } == true
                "coerceIn" -> arguments.firstOrNull()?.let { isPositive(it, function, seen) } == true
                else -> false
            }
        }

        private fun qualifiedIsPositive(
            expression: KtDotQualifiedExpression,
            function: KtNamedFunction?,
            seen: Set<KtProperty>,
        ): Boolean {
            val selector = expression.selectorExpression
            if (selector is KtNameReferenceExpression) {
                val name = selector.getReferencedName()
                if (name in positiveSelectors) {
                    return isPositive(expression.receiverExpression, function, seen)
                }
                if (constantsByName.containsKey(name)) {
                    return resolveConstants(name, selector).any { property ->
                        property !in seen && property.initializer?.let {
                            isPositive(it, null, seen + property)
                        } == true
                    }
                }
                return false
            }
            if (selector is KtCallExpression) {
                return callIsPositive(selector, function, seen)
            }
            return false
        }

        private fun nameIsPositive(
            expression: KtNameReferenceExpression,
            function: KtNamedFunction?,
            seen: Set<KtProperty>,
        ): Boolean {
            val name = expression.getReferencedName()
            val properties = immutableProperties(name, expression, function)
            if (properties.isEmpty()) return false
            return properties.all { property ->
                !property.isVar && property !in seen &&
                    property.initializer?.let { initializer ->
                        val initializerFunction = if (property.parents.filterIsInstance<KtNamedFunction>().any()) function else null
                        isPositive(initializer, initializerFunction, seen + property)
                    } == true
            }
        }

        fun isPositive(
            expression: KtExpression?,
            function: KtNamedFunction?,
            seen: Set<KtProperty> = emptySet(),
        ): Boolean {
            if (expression == null) return false
            evalNumeric(expression, function, seen)?.let { return it > 0L }
            return when (expression) {
                is KtParenthesizedExpression -> isPositive(expression.expression, function, seen)
                is KtPrefixExpression -> expression.operationToken == KtTokens.PLUS &&
                    isPositive(expression.baseExpression, function, seen)
                is KtDotQualifiedExpression -> qualifiedIsPositive(expression, function, seen)
                is KtCallExpression -> callIsPositive(expression, function, seen)
                is KtNameReferenceExpression -> nameIsPositive(expression, function, seen)
                is KtWhenExpression -> expression.entries.isNotEmpty() && expression.entries.all { entry ->
                    val branch = entry.expression
                    branch != null && isPositive(branch, function, seen)
                }
                is KtBinaryExpression -> {
                    // Multiplication by a positive literal preserves positivity for bounded
                    // interval conversions (e.g. seconds * 1000L). Subtraction/clamps to zero
                    // intentionally return false so they fail closed.
                    if (expression.operationToken != KtTokens.MUL) return false
                    val leftNumeric = evalNumeric(expression.left, function, seen)
                    val rightNumeric = evalNumeric(expression.right, function, seen)
                    (leftNumeric != null && leftNumeric > 0L && isPositive(expression.right, function, seen)) ||
                        (rightNumeric != null && rightNumeric > 0L && isPositive(expression.left, function, seen))
                }
                else -> false
            }
        }
    }

    private fun waitKind(
        call: KtCallExpression,
        aliases: Map<String, String>,
        localFunctions: Set<String>,
    ): String? {
        val raw = call.calleeExpression?.text ?: return null
        val resolved = aliases[raw] ?: raw
        if (resolved !in waits) return null
        if (resolved in localFunctions && call.receiverText() != "kotlinx.coroutines") return null
        return resolved
    }

    private fun timeoutBlock(call: KtCallExpression): KtElement? =
        call.lambdaArguments.lastOrNull { it.getArgumentName() == null }?.getLambdaExpression()?.bodyExpression

    private fun receiverFlowKind(call: KtCallExpression): String? {
        val receiver = call.receiverText()?.substringAfterLast('.') ?: return null
        val function = call.parents.filterIsInstance<KtNamedFunction>().firstOrNull()
        val file = call.containingKtFile
        val localProperty =
            function?.collectDescendantsOfType<KtProperty>()
                ?.filter { it.name == receiver && it.textOffset < call.textOffset }
                ?.maxByOrNull { it.textOffset }
        val classProperty =
            file.collectDescendantsOfType<KtProperty>()
                .filter { it.name == receiver && it.textOffset < call.textOffset }
                .maxByOrNull { it.textOffset }
        val property = localProperty ?: classProperty
        val initializerKind =
            (property?.initializer as? KtCallExpression)?.calleeExpression?.text?.substringAfterLast('.')
        val typeText =
            property?.typeReference?.text
                ?: function?.valueParameters?.firstOrNull { it.name == receiver }?.typeReference?.text
        return when {
            initializerKind?.contains("SharedFlow") == true -> "shared"
            initializerKind?.contains("StateFlow") == true -> "state"
            typeText?.contains("SharedFlow") == true -> "shared"
            typeText?.contains("StateFlow") == true -> "state"
            else -> null
        }
    }

    private fun blockHasBlockingWait(
        root: KtElement,
        aliases: Map<String, String>,
        localFunctions: Set<String>,
        index: SourceIndex,
        seen: Set<KtNamedFunction> = emptySet(),
    ): Boolean =
        callsIn(root).any { call ->
            val raw = call.calleeExpression?.text ?: return@any false
            val resolved = aliases[raw] ?: raw
            val function = call.parents.filterIsInstance<KtNamedFunction>().firstOrNull()
            when {
                resolved in guaranteedSuspendCalls -> true
                resolved == "delay" -> {
                    val argument = call.valueArguments.firstOrNull()?.getArgumentExpression()
                    argument != null && index.isPositive(argument, function)
                }
                resolved == "first" -> {
                    when (receiverFlowKind(call)) {
                        "shared" -> true
                        "state" -> call.lambdaArguments.isNotEmpty()
                        else -> false
                    }
                }
                resolved in timeoutWaits -> {
                    val argument = call.valueArguments.firstOrNull()?.getArgumentExpression()
                    val block = timeoutBlock(call)
                    argument != null &&
                        block != null &&
                        index.isPositive(argument, function) &&
                        blockHasBlockingWait(block, aliases, localFunctions, index, seen)
                }
                else -> {
                    val helper = index.resolveHelper(call, aliases) ?: return@any false
                    if (helper in seen) return@any false
                    val body = helper.bodyExpression ?: return@any false
                    val helperFile = helper.containingKtFile
                    blockHasBlockingWait(
                        body,
                        helperFile.aliases(),
                        helperFile.collectDescendantsOfType<KtNamedFunction>().mapNotNull { it.name }.toSet(),
                        index,
                        seen + helper,
                    )
                }
            }
        }

    private fun gatherWaits(
        root: KtElement,
        aliases: Map<String, String>,
        localFunctions: Set<String>,
        index: SourceIndex,
    ): List<DeadlineWaitEvidence> {
        val evidence = mutableListOf<DeadlineWaitEvidence>()

        fun visit(call: KtCallExpression, viaHelper: String?, seen: Set<KtNamedFunction>) {
            val kind = waitKind(call, aliases, localFunctions)
            if (kind != null) {
                val argument = call.valueArguments.firstOrNull()?.getArgumentExpression()
                val function = call.parents.filterIsInstance<KtNamedFunction>().firstOrNull()
                val positive = argument != null && index.isPositive(argument, function)
                val mustSuspend =
                    when (kind) {
                        in timeoutWaits -> timeoutBlock(call)?.let { block ->
                            blockHasBlockingWait(block, aliases, localFunctions, index)
                        } == true
                        "delay" -> positive
                        else -> true
                    }
                val argumentText = argument?.text?.replace(Regex("\\s+"), " ")?.take(80).orEmpty()
                evidence += DeadlineWaitEvidence(call, kind, argumentText, positive, mustSuspend, viaHelper)
                return
            }

            val helper = index.resolveHelper(call, aliases) ?: return
            if (helper in seen) return
            val helperName = helper.name ?: "<helper>"
            val body = helper.bodyExpression ?: return
            val path = viaHelper?.let { "$it -> $helperName" } ?: helperName
            callsIn(body).forEach { nested -> visit(nested, path, seen + helper) }
        }

        callsIn(root).forEach { call -> visit(call, null, emptySet()) }
        return evidence.distinctBy { it.call }
    }

    private fun isApproved(sourcePath: String, file: KtFile): Boolean =
        if (sourcePath.isNotBlank()) {
            approvedPath.matches(sourcePath)
        } else {
            file.packageFqName.asString() == APPROVED_PACKAGE
        }

    private fun owner(element: KtElement): String =
        element.parents.filterIsInstance<KtNamedDeclaration>()
            .filter { it is KtClassOrObject || it is KtNamedFunction }
            .mapNotNull { it.name }.toList().asReversed().joinToString(".")

    private fun inspect(
        file: KtFile,
        sourcePath: String,
        index: SourceIndex,
    ): List<DeadlineSite> {
        val aliases = file.aliases()
        val localFunctions =
            file.collectDescendantsOfType<KtNamedFunction>().mapNotNull { it.name }.toSet()
        val approved = isApproved(sourcePath, file)
        return file.collectDescendantsOfType<KtLoopExpression>().mapNotNull { loop ->
            val body = loop.body ?: return@mapNotNull null
            val evidence = gatherWaits(body, aliases, localFunctions, index)
            if (evidence.isEmpty()) return@mapNotNull null
            val positive = evidence.all { it.positive && it.mustSuspend }
            val violation = if (!approved && !positive) VIOLATION else null
            val loopKind = when (loop) {
                is KtWhileExpression -> "while"
                is KtDoWhileExpression -> "do-while"
                is KtForExpression -> "for"
                else -> "loop"
            }
            val waitSummary = evidence.joinToString(", ") { item ->
                val prefix = item.viaHelper?.let { "$it -> " } ?: ""
                prefix + "${item.kind}(${item.argumentText})"
            }
            val ownership = when {
                approved -> APPROVED_OWNERSHIP
                violation != null -> RAW_OWNERSHIP
                else -> BOUNDED_OWNERSHIP
            }
            DeadlineSite(loop, "$loopKind: $waitSummary", ownership, violation)
        }
    }

    fun scan(sources: List<Source>): List<Finding> {
        val index = SourceIndex(sources)
        return sources.flatMap { source ->
            inspect(source.file, source.path, index).map { site ->
                val line = source.file.viewProvider.document!!.getLineNumber(site.element.textOffset) + 1
                Finding(
                    path = source.path,
                    line = line,
                    owner = owner(site.element),
                    operation = site.operation,
                    ownership = site.ownership,
                    violation = site.violation,
                    rule = RULE,
                )
            }
        }.distinctBy {
            listOf(it.path, it.line, it.rule, it.owner, it.operation, it.ownership, it.violation)
        }
    }

    fun inspect(file: KtFile): List<DeadlineSite> =
        inspect(file, sourcePath = "", SourceIndex(listOf(Source("", file))))
}
