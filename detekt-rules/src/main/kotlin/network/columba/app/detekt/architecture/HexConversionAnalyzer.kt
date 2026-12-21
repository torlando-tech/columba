package network.columba.app.detekt.architecture

import java.io.File
import network.columba.app.detekt.dump.DumpEnv
import org.jetbrains.kotlin.psi.KtArrayAccessExpression
import org.jetbrains.kotlin.psi.KtBinaryExpression
import org.jetbrains.kotlin.psi.KtBlockExpression
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtClass
import org.jetbrains.kotlin.psi.KtConstantExpression
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtForExpression
import org.jetbrains.kotlin.psi.KtLambdaExpression
import org.jetbrains.kotlin.psi.KtLiteralStringTemplateEntry
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtParameter
import org.jetbrains.kotlin.psi.KtParenthesizedExpression
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtSafeQualifiedExpression
import org.jetbrains.kotlin.psi.KtStringTemplateExpression
import org.jetbrains.kotlin.psi.KtThisExpression
import org.jetbrains.kotlin.psi.KtTreeVisitorVoid
import org.jetbrains.kotlin.psi.KtReturnExpression
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType
import org.jetbrains.kotlin.psi.psiUtil.parents

/** One deterministic, repository-relative architecture finding. */
data class HexConversionFinding(
    val ruleId: String,
    val module: String,
    val sourceSet: String,
    val file: String,
    val line: Int,
    val enclosingSymbol: String?,
    val cause: String,
    val ownershipPath: String,
    val remediation: String,
)

/**
 * Full-source hex-conversion architecture rule.
 *
 * The scanner reads Kotlin PSI directly rather than relying on a detekt rule,
 * so annotation suppressions cannot hide findings. Detection is based on
 * argument/type evidence instead of helper names:
 *
 *  - `HexPerByteFormat`: hex format strings (`%02x`, `%02X`, …) applied to a
 *    byte value (lambda byte, loop byte, ByteArray index, `toByte`,
 *    `toInt() and 0xFF`) by extension `format` or qualified/static `format`.
 *  - `HexChunkedDecode`: `chunked(2)` string chunks converted to bytes via
 *    `toInt(16)`/`toIntOrNull(16)`/`Integer.parseInt(..., 16)` plus `toByte`
 *    or a bytes-mapping chain, including intermediate locals, aliases, loops
 *    and local helper aliases.
 *
 * Production sources only (`src/<sourceSet>` except test/androidTest/testFixtures);
 * test oracles and fixtures are intentionally out of scope.
 */
object HexConversionAnalyzer {
    const val PER_BYTE_FORMAT_RULE = "HexPerByteFormat"
    const val CHUNKED_DECODE_RULE = "HexChunkedDecode"

    private const val FORMAT_REMEDIATION =
        "Route through network.columba.app.domain.util.HexCodec.encode / encodeDelimited / encodeUpperByte."
    private const val DECODE_REMEDIATION =
        "Route through network.columba.app.domain.util.HexCodec.decodeStrict or the matching typed legacy adapter."

    private val SKIPPED_SOURCE_SEGMENTS = setOf(
        "test",
        "androidTest",
        "testFixtures",
        "generated",
        "build",
    )
    private val BYTE_LOOP_CALLS = setOf(
        "joinToString",
        "forEach",
        "forEachIndexed",
        "map",
        "mapIndexed",
        "mapNotNull",
        "mapIndexedNotNull",
        "filter",
        "filterIndexed",
        "filterNot",
        "fold",
        "reduce",
        "run",
        "also",
        "let",
        "any",
        "all",
        "none",
        "count",
        "sumOf",
        "max",
        "min",
        "first",
        "last",
        "find",
        "firstOrNull",
        "lastOrNull",
        "partition",
        "windowed",
    )

    fun scan(root: File): List<HexConversionFinding> {
        val absoluteRoot = root.absoluteFile
        val findings = ArrayList<HexConversionFinding>()
        absoluteRoot.listFiles { dir -> dir.isDirectory && dir.resolve("build.gradle.kts").isFile }
            ?.sortedBy { it.name }
            ?.forEach { module ->
                val moduleName = module.name
                val srcDir = module.resolve("src")
                if (!srcDir.isDirectory) return@forEach
                srcDir.walkTopDown()
                    .filter { it.isFile && it.extension == "kt" }
                    .forEach { file ->
                        val relPath = file.relativeTo(absoluteRoot).path
                        val segments = relPath.split('/')
                        if (segments.any { it in SKIPPED_SOURCE_SEGMENTS }) return@forEach
                        val sourceSet = segments.getOrNull(2) ?: "main"
                        findings += analyzeSource(moduleName, sourceSet, relPath, file.readText())
                    }
            }
        return findings.sortedWith(
            compareBy<HexConversionFinding>(
                { it.ruleId },
                { it.file },
                { it.line },
                { it.cause },
            ),
        )
    }

    fun analyzeSource(
        module: String,
        sourceSet: String,
        relPath: String,
        text: String,
    ): List<HexConversionFinding> {
        val file = DumpEnv.parse(relPath.substringAfterLast('/'), text)
        val context = AnalysisContext(module, sourceSet, relPath, file)
        return context.scan()
    }

    private class AnalysisContext(
        private val module: String,
        private val sourceSet: String,
        private val relPath: String,
        private val file: org.jetbrains.kotlin.psi.KtFile,
    ) {
        private val findings = ArrayList<HexConversionFinding>()
        private val seenLines = HashSet<String>()
        private val chunkedAliasFunctions: Set<String> = collectChunkedAliasFunctions()

        fun scan(): List<HexConversionFinding> {
            file.accept(
                object : KtTreeVisitorVoid() {
                    override fun visitCallExpression(expression: KtCallExpression) {
                        super.visitCallExpression(expression)
                        checkFormatCall(expression)
                        if (isChunked2Call(expression)) {
                            checkChunkedRoot(expression)
                        } else if (calleeName(expression) in chunkedAliasFunctions) {
                            checkChunkedRoot(expression)
                        }
                    }
                },
            )
            return findings
        }

        // ------------------------------------------------------------------
        // Per-byte formatting rule
        // ------------------------------------------------------------------

        private fun checkFormatCall(call: KtCallExpression) {
            val callee = calleeName(call) ?: return
            if (callee != "format") return

            val qualified = call.parent as? KtDotQualifiedExpression
            val receiver = qualified?.receiverExpression
            val args = call.valueArguments.map { it.getArgumentExpression() }

            val receiverFormat =
                receiver?.let { constantString(it) }?.takeIf { it.containsPerByteHexSpecifier() }
            val formatIndex = args.indexOfFirst { arg ->
                constantString(arg)?.containsPerByteHexSpecifier() == true
            }

            val byteArg: KtExpression? =
                when {
                    receiverFormat != null -> args.firstOrNull { isByteValue(it) }
                    formatIndex >= 0 -> args.drop(formatIndex + 1).firstOrNull { isByteValue(it) }
                    else -> null
                }

            if (byteArg == null) return

            val line = call.textOffsetLine()
            report(
                ruleId = PER_BYTE_FORMAT_RULE,
                element = call,
                line = line,
                cause = "Per-byte hex formatting through a format string on a byte expression",
                remediation = FORMAT_REMEDIATION,
            )
        }

        private fun String.containsPerByteHexSpecifier(): Boolean =
            Regex("""%\d*[xX]""").containsMatchIn(this)

        // ------------------------------------------------------------------
        // Chunk-list hex decode rule
        // ------------------------------------------------------------------

        private fun checkChunkedRoot(root: KtExpression) {
            if (!hasDownstreamByteConversion(root, HashSet(), 0)) return
            report(
                ruleId = CHUNKED_DECODE_RULE,
                element = root,
                line = root.textOffsetLine(),
                cause = "Hex decoding builds chunked(2) string chunks and converts them through a temporary chunk list",
                remediation = DECODE_REMEDIATION,
            )
        }

        private fun isChunked2Call(call: KtCallExpression): Boolean {
            if (calleeName(call) != "chunked") return false
            val args = call.valueArguments
            val sizeArg =
                args.firstOrNull { it.getArgumentName()?.text == "size" }
                    ?: args.firstOrNull { it.getArgumentName() == null }
                    ?: return false
            return intLiteralValue(sizeArg.getArgumentExpression()) == 2
        }

        private fun hasDownstreamByteConversion(
            root: KtExpression,
            visitedProperties: MutableSet<KtProperty>,
            depth: Int,
        ): Boolean {
            if (depth > 6) return false

            var current: KtExpression = root
            val rootParent = root.parent
            if (rootParent is KtDotQualifiedExpression && rootParent.selectorExpression == root) {
                current = rootParent
            } else if (rootParent is KtSafeQualifiedExpression && rootParent.selectorExpression == root) {
                current = rootParent
            }
            var parseFound = false
            var byteFound = false

            // Walk the receiver chain upward through dot/safe-qualified calls and
            // record evidence on every selector in the chain.
            while (true) {
                val parent = current.parent
                val next: KtExpression? =
                    when {
                        parent is KtDotQualifiedExpression && parent.receiverExpression == current -> parent
                        parent is KtSafeQualifiedExpression && parent.receiverExpression == current -> parent
                        parent is KtArrayAccessExpression && parent.arrayExpression == current -> parent
                        else -> null
                    }
                if (next == null) break
                if (next is KtDotQualifiedExpression || next is KtSafeQualifiedExpression) {
                    val selector = (next as? KtDotQualifiedExpression)?.selectorExpression
                        ?: (next as KtSafeQualifiedExpression).selectorExpression
                    if (selector is KtCallExpression) {
                        val name = calleeName(selector)
                        if (callIsHexParse(selector)) parseFound = true
                        if (name in BYTE_LOOP_CALLS) {
                            val lambdaBodies = selector.valueArguments
                                .mapNotNull { it.getArgumentExpression() }
                                .filterIsInstance<KtLambdaExpression>()
                                .map { it.bodyExpression }
                            for (body in lambdaBodies) {
                                if (body != null && containsHexParse(body)) parseFound = true
                                if (body != null && containsByteConversion(body)) byteFound = true
                            }
                        }
                        if (name == "toByte" || name == "toByteArray" || name == "toByteArrayOrNull") {
                            byteFound = true
                        }
                    }
                    current = next
                } else {
                    current = next
                }
            }

            if (parseFound && byteFound) return true

            // Loop range: for (chunk in chunks) { ... chunk.toInt(16).toByte() ... }
            val loop = current.parents.filterIsInstance<KtForExpression>().firstOrNull()
            if (loop != null && containsHexParse(loop) && containsByteConversion(loop)) {
                return true
            }

            // Property initializer: follow all references to an intermediate local alias.
            val property = (current.parent as? KtProperty) ?: root.parent as? KtProperty
            if (property != null && (property.initializer == current || property.initializer == root)) {
                val name = property.name ?: return false
                if (visitedProperties.add(property)) {
                    val references = file.collectDescendantsOfType<KtNameReferenceExpression>()
                        .filter { it.getReferencedName() == name }
                        .filter { ref -> !isDeclarationName(ref) }
                    for (ref in references) {
                        if (hasDownstreamByteConversion(ref, visitedProperties, depth + 1)) return true
                    }
                }
            }

            // Call argument/return: a function alias call is handled at its call sites;
            // direct argument passing to a known conversion helper is out of scope.
            return parseFound && byteFound
        }

        private fun isDeclarationName(ref: KtNameReferenceExpression): Boolean =
            ref.parent is KtProperty && (ref.parent as KtProperty).nameIdentifier == ref

        private fun callIsHexParse(call: KtCallExpression): Boolean {
            val name = calleeName(call) ?: return false
            val args = call.valueArguments.mapNotNull { it.getArgumentExpression() }
            return when (name) {
                "toInt", "toIntOrNull" -> args.any { intLiteralValue(it) == 16 }
                "parseInt", "parseUnsignedInt", "valueOf" -> args.any { intLiteralValue(it) == 16 }
                "digit" -> args.any { intLiteralValue(it) == 16 }
                else -> false
            }
        }

        private fun containsHexParse(expression: KtExpression): Boolean =
            (expression is KtCallExpression && callIsHexParse(expression)) ||
                expression.collectDescendantsOfType<KtCallExpression>().any { callIsHexParse(it) }

        private fun callIsByteConversion(call: KtCallExpression): Boolean =
            when (calleeName(call)) {
                "toByte", "toByteArray", "toByteArrayOrNull" -> true
                else -> false
            }

        private fun containsByteConversion(expression: KtExpression): Boolean =
            (expression is KtCallExpression && callIsByteConversion(expression)) ||
                expression.collectDescendantsOfType<KtCallExpression>().any { callIsByteConversion(it) }

        private fun collectChunkedAliasFunctions(): Set<String> {
            val names = HashSet<String>()
            file.collectDescendantsOfType<KtNamedFunction>().forEach { fn ->
                val bodyValue = functionBodyExpression(fn)
                if (bodyValue != null && kindOfExpression(bodyValue) == ValueKind.CHUNKED2) {
                    fn.name?.let { names += it }
                }
            }
            return names
        }

        private fun functionBodyExpression(fn: KtNamedFunction): KtExpression? {
            val body = fn.bodyExpression ?: return null
            if (body is KtBlockExpression) {
                val last = body.statements.lastOrNull()
                if (last is KtReturnExpression) return last.returnedExpression
                if (last is KtExpression) return last
                return null
            }
            return body as? KtExpression
        }

        // ------------------------------------------------------------------
        // Type / argument evidence
        // ------------------------------------------------------------------

        private enum class ValueKind {
            BYTE,
            INT_BYTE,
            BYTE_ARRAY,
            BYTE_COLLECTION,
            CHUNKED2,
            CHUNKED_ELEMENT,
            CHUNKED_BYTES,
            STRING,
            STRING_COLLECTION,
            INT,
            THIS,
            UNKNOWN,
        }

        private fun isByteValue(expr: KtExpression?): Boolean =
            expr != null && kindOfExpression(expr).let {
                it == ValueKind.BYTE || it == ValueKind.INT_BYTE
            }

        private fun kindOfExpression(
            expression: KtExpression?,
            visiting: MutableSet<KtExpression> = HashSet(),
        ): ValueKind {
            if (expression == null) return ValueKind.UNKNOWN
            if (!visiting.add(expression)) return ValueKind.UNKNOWN
            try {
                return when (expression) {
                    is KtParenthesizedExpression -> kindOfExpression(expression.expression, visiting)
                    is KtStringTemplateExpression -> ValueKind.STRING
                    is KtConstantExpression -> ValueKind.INT
                    is KtNameReferenceExpression -> resolveNameKind(expression, visiting)
                    is KtThisExpression -> resolveThisKind(expression)
                    is KtArrayAccessExpression -> {
                        when (kindOfExpression(expression.arrayExpression, visiting)) {
                            ValueKind.BYTE_ARRAY -> ValueKind.BYTE
                            ValueKind.BYTE_COLLECTION -> ValueKind.BYTE
                            ValueKind.CHUNKED2 -> ValueKind.CHUNKED_ELEMENT
                            else -> ValueKind.UNKNOWN
                        }
                    }
                    is KtReturnExpression -> kindOfExpression(expression.returnedExpression, visiting)
                    is KtBinaryExpression -> {
                        val op = expression.operationReference.text
                        if (op == "and" && intLiteralValue(expression.right) == 255) {
                            when (kindOfExpression(expression.left, visiting)) {
                                ValueKind.INT, ValueKind.BYTE, ValueKind.INT_BYTE -> ValueKind.INT_BYTE
                                else -> ValueKind.UNKNOWN
                            }
                        } else {
                            ValueKind.UNKNOWN
                        }
                    }
                    is KtDotQualifiedExpression -> {
                        val receiverKind = kindOfExpression(expression.receiverExpression, visiting)
                        val selector = expression.selectorExpression
                        if (selector is KtCallExpression) {
                            callResultKind(selector, receiverKind, visiting)
                        } else {
                            ValueKind.UNKNOWN
                        }
                    }
                    is KtSafeQualifiedExpression -> {
                        val receiverKind = kindOfExpression(expression.receiverExpression, visiting)
                        val selector = expression.selectorExpression
                        if (selector is KtCallExpression) {
                            callResultKind(selector, receiverKind, visiting)
                        } else {
                            ValueKind.UNKNOWN
                        }
                    }
                    is KtCallExpression -> {
                        val name = calleeName(expression)
                        val receiverKind = implicitReceiverKind(expression)
                        when (name) {
                            "ByteArray" -> ValueKind.BYTE_ARRAY
                            "byteArrayOf" -> ValueKind.BYTE_ARRAY
                            "chunked" -> if (isChunked2Call(expression)) ValueKind.CHUNKED2 else ValueKind.UNKNOWN
                            "toByte" -> ValueKind.BYTE
                            "toByteArray" -> ValueKind.BYTE_ARRAY
                            "toList" -> ValueKind.BYTE_COLLECTION
                            "joinToString", "format" -> ValueKind.STRING
                            "parseInt", "parseUnsignedInt", "valueOf", "toInt", "toIntOrNull" -> ValueKind.INT
                            else -> callResultKind(expression, receiverKind, visiting)
                        }
                    }
                    else -> ValueKind.UNKNOWN
                }
            } finally {
                visiting.remove(expression)
            }
        }

        private fun callResultKind(
            call: KtCallExpression,
            receiverKind: ValueKind,
            visiting: MutableSet<KtExpression>,
        ): ValueKind {
            val name = calleeName(call) ?: return ValueKind.UNKNOWN
            return when (name) {
                "toByte" -> ValueKind.BYTE
                "toByteArray", "toByteArrayOrNull" -> ValueKind.BYTE_ARRAY
                "toInt", "toIntOrNull", "parseInt", "parseUnsignedInt", "valueOf" -> ValueKind.INT
                "toList", "asIterable" -> ValueKind.BYTE_COLLECTION
                "take", "drop", "slice", "sorted", "distinct" -> {
                    when (receiverKind) {
                        ValueKind.BYTE_ARRAY, ValueKind.BYTE_COLLECTION, ValueKind.CHUNKED2 -> {
                            if (name == "take" || name == "drop" || name == "slice") ValueKind.BYTE_COLLECTION else receiverKind
                        }
                        ValueKind.CHUNKED_BYTES -> ValueKind.CHUNKED_BYTES
                        else -> ValueKind.UNKNOWN
                    }
                }
                "copyOf", "copyOfRange", "plus", "reversed", "sortedArray", "also" -> {
                    when (receiverKind) {
                        ValueKind.BYTE_ARRAY -> ValueKind.BYTE_ARRAY
                        ValueKind.CHUNKED2 -> ValueKind.CHUNKED2
                        ValueKind.CHUNKED_BYTES -> ValueKind.CHUNKED_BYTES
                        else -> ValueKind.UNKNOWN
                    }
                }
                "map", "mapNotNull", "mapIndexed", "mapIndexedNotNull" -> {
                    if (receiverKind == ValueKind.CHUNKED2) {
                        val lambda = call.valueArguments
                            .mapNotNull { it.getArgumentExpression() }
                            .filterIsInstance<KtLambdaExpression>()
                            .firstOrNull()
                        val body = lambda?.bodyExpression
                        if (body != null && containsHexParse(body) && containsByteConversion(body)) {
                            ValueKind.CHUNKED_BYTES
                        } else {
                            ValueKind.UNKNOWN
                        }
                    } else if (receiverKind == ValueKind.BYTE_ARRAY || receiverKind == ValueKind.BYTE_COLLECTION) {
                        val lambda = call.valueArguments
                            .mapNotNull { it.getArgumentExpression() }
                            .filterIsInstance<KtLambdaExpression>()
                            .firstOrNull()
                        val body = lambda?.bodyExpression
                        if (body != null && kindOfExpression(body, visiting).let {
                                it == ValueKind.BYTE || it == ValueKind.BYTE_ARRAY || it == ValueKind.BYTE_COLLECTION
                            }
                        ) {
                            ValueKind.BYTE_COLLECTION
                        } else {
                            ValueKind.UNKNOWN
                        }
                    } else {
                        ValueKind.UNKNOWN
                    }
                }
                "chunked" -> if (isChunked2Call(call)) ValueKind.CHUNKED2 else ValueKind.UNKNOWN
                "joinToString", "format" -> ValueKind.STRING
                "run", "let" -> {
                    val lambda = call.valueArguments
                        .mapNotNull { it.getArgumentExpression() }
                        .filterIsInstance<KtLambdaExpression>()
                        .firstOrNull()
                    lambda?.bodyExpression?.let { kindOfExpression(it, visiting) } ?: receiverKind
                }
                else -> ValueKind.UNKNOWN
            }
        }

        private fun resolveThisKind(expression: KtThisExpression): ValueKind {
            val fn = expression.parents.filterIsInstance<KtNamedFunction>().firstOrNull()
            if (fn != null) {
                val receiverType = fn.receiverTypeReference?.text ?: return ValueKind.UNKNOWN
                return typeRefKind(receiverType)
            }
            val cls = expression.parents.filterIsInstance<KtClass>().firstOrNull()
            if (cls != null) {
                val label = expression.getLabelName()
                if (label != null) return ValueKind.UNKNOWN
                // `this` in a class is not known to be byte-shaped without a member
                // type lookup; leave it unknown so a class member of arbitrary type
                // is not misclassified.
            }
            return ValueKind.UNKNOWN
        }

        private fun resolveNameKind(
            nameRef: KtNameReferenceExpression,
            visiting: MutableSet<KtExpression>,
        ): ValueKind {
            val name = nameRef.getReferencedName()
            // Walk lexical scopes from innermost outward so a closer local
            // declaration shadows an outer lambda parameter.
            var node = nameRef.parent
            while (node != null) {
                when (node) {
                    is KtBlockExpression -> {
                        val property = node.statements
                            .filterIsInstance<KtProperty>()
                            .firstOrNull { it.name == name && it.textRange.endOffset <= nameRef.textRange.startOffset }
                        if (property != null) {
                            val explicit = property.typeReference?.text?.let { typeRefKind(it) }
                            if (explicit != null && explicit != ValueKind.UNKNOWN) return explicit
                            val init = property.initializer
                            if (init != null) return kindOfExpression(init, visiting)
                            return ValueKind.UNKNOWN
                        }
                    }
                    is KtLambdaExpression -> {
                        val params = node.valueParameters
                        val param = params.firstOrNull { it.name == name }
                        val isImplicitIt = params.isEmpty() && name == "it"
                        if (param != null || isImplicitIt) {
                            if (param != null) {
                                val explicit = param.typeReference?.text?.let { typeRefKind(it) }
                                if (explicit != null && explicit != ValueKind.UNKNOWN) return explicit
                            }
                            return lambdaParameterKind(node, name)
                        }
                    }
                    is KtForExpression -> {
                        if (node.loopParameter?.name == name) {
                            val rangeKind = kindOfExpression(node.loopRange, visiting)
                            return when (rangeKind) {
                                ValueKind.BYTE_ARRAY, ValueKind.BYTE_COLLECTION -> ValueKind.BYTE
                                ValueKind.CHUNKED2 -> ValueKind.CHUNKED_ELEMENT
                                else -> ValueKind.UNKNOWN
                            }
                        }
                    }
                    is KtNamedFunction -> {
                        val param = node.valueParameters.firstOrNull { it.name == name }
                        if (param != null) {
                            val explicit = param.typeReference?.text?.let { typeRefKind(it) }
                            if (explicit != null && explicit != ValueKind.UNKNOWN) return explicit
                            return ValueKind.UNKNOWN
                        }
                    }
                    is KtClass -> {
                        val param = node.primaryConstructor?.valueParameters?.firstOrNull { it.name == name }
                        if (param != null) {
                            val explicit = param.typeReference?.text?.let { typeRefKind(it) }
                            if (explicit != null && explicit != ValueKind.UNKNOWN) return explicit
                            return ValueKind.UNKNOWN
                        }
                        val property = node.body?.properties?.firstOrNull { it.name == name }
                        if (property != null) {
                            val explicit = property.typeReference?.text?.let { typeRefKind(it) }
                            if (explicit != null && explicit != ValueKind.UNKNOWN) return explicit
                            val init = property.initializer
                            if (init != null) return kindOfExpression(init, visiting)
                            return ValueKind.UNKNOWN
                        }
                    }
                }
                node = node.parent
            }
            val fileProperty = file.declarations.filterIsInstance<KtProperty>().firstOrNull { it.name == name }
            if (fileProperty != null) {
                val explicit = fileProperty.typeReference?.text?.let { typeRefKind(it) }
                if (explicit != null && explicit != ValueKind.UNKNOWN) return explicit
                val init = fileProperty.initializer
                if (init != null) return kindOfExpression(init, visiting)
            }
            return ValueKind.UNKNOWN
        }

        private fun findDeclaration(
            name: String,
            context: KtExpression,
        ): org.jetbrains.kotlin.psi.KtDeclaration? {
            var node = context.parent
            while (node != null) {
                when (node) {
                    is KtBlockExpression -> {
                        node.statements.filterIsInstance<KtProperty>().forEach { prop ->
                            if (prop.name == name) return prop
                        }
                    }
                    is KtNamedFunction -> {
                        node.valueParameters.firstOrNull { it.name == name }?.let { return it }
                        val bodyBlock = node.bodyExpression as? KtBlockExpression
                        bodyBlock?.statements?.filterIsInstance<KtProperty>()?.forEach { prop ->
                            if (prop.name == name) return prop
                        }
                    }
                    is KtClass -> {
                        node.primaryConstructor?.valueParameters?.firstOrNull { it.name == name }?.let { return it }
                        node.body?.properties?.firstOrNull { it.name == name }?.let { return it }
                    }
                }
                node = node.parent
            }
            file.declarations.filterIsInstance<KtProperty>().firstOrNull { it.name == name }?.let { return it }
            return null
        }

        private fun implicitReceiverKind(call: KtCallExpression): ValueKind {
            val qualified = call.parent
            if (qualified is KtDotQualifiedExpression && qualified.selectorExpression == call) {
                return kindOfExpression(qualified.receiverExpression)
            }
            if (qualified is KtSafeQualifiedExpression && qualified.selectorExpression == call) {
                return kindOfExpression(qualified.receiverExpression)
            }
            val fn = call.parents.filterIsInstance<KtNamedFunction>().firstOrNull()
            val receiverType = fn?.receiverTypeReference ?: return ValueKind.UNKNOWN
            return typeRefKind(receiverType.text)
        }

        private fun lambdaParameterKind(
            lambda: KtLambdaExpression,
            name: String,
        ): ValueKind {
            var node = lambda.parent
            while (node != null && node !is KtCallExpression) node = node.parent
            val call = node as? KtCallExpression ?: return ValueKind.UNKNOWN
            val callName = calleeName(call) ?: return ValueKind.UNKNOWN
            val callReceiverKind = implicitReceiverKind(call)
            val params = lambda.valueParameters.map { it.name }
            val isExplicitParam = params.contains(name)
            val isImplicitIt = params.isEmpty() && name == "it"
            if (!isExplicitParam && !isImplicitIt) return ValueKind.UNKNOWN

            if (callReceiverKind == ValueKind.CHUNKED2) {
                return ValueKind.CHUNKED_ELEMENT
            }
            if (callReceiverKind == ValueKind.CHUNKED_BYTES) {
                return ValueKind.BYTE
            }
            if (callReceiverKind == ValueKind.BYTE_ARRAY || callReceiverKind == ValueKind.BYTE_COLLECTION) {
                if (callName in BYTE_LOOP_CALLS) {
                    return when {
                        callName in setOf("forEachIndexed", "mapIndexed", "mapIndexedNotNull", "filterIndexed") -> {
                            val idx = if (isExplicitParam) params.indexOf(name) else 0
                            if (idx == 1) ValueKind.BYTE else ValueKind.INT
                        }
                        callName == "fold" || callName == "reduce" -> {
                            val idx = if (isExplicitParam) params.indexOf(name) else 0
                            if (idx == 0) ValueKind.BYTE_COLLECTION else ValueKind.BYTE
                        }
                        callName == "joinToString" -> ValueKind.BYTE
                        else -> ValueKind.BYTE
                    }
                }
                if (isImplicitIt || isExplicitParam) {
                    return if (callName in BYTE_LOOP_CALLS) ValueKind.BYTE else ValueKind.UNKNOWN
                }
            }
            if (callName == "let" || callName == "run" || callName == "also") {
                return callReceiverKind
            }
            return ValueKind.UNKNOWN
        }

        private fun typeRefKind(typeText: String): ValueKind {
            val normalized = typeText.replace(" ", "").removeSuffix("?")
            return when {
                normalized == "ByteArray" -> ValueKind.BYTE_ARRAY
                normalized == "Byte" -> ValueKind.BYTE
                normalized in setOf("List<Byte>", "MutableList<Byte>", "Array<Byte>", "Iterable<Byte>", "ByteArray.Indexed") -> ValueKind.BYTE_COLLECTION
                normalized == "String" -> ValueKind.STRING
                normalized in setOf("List<String>", "MutableList<String>", "Array<String>") -> ValueKind.STRING_COLLECTION
                normalized == "Int" || normalized == "Int?" -> ValueKind.INT
                normalized == "this" -> ValueKind.THIS
                else -> ValueKind.UNKNOWN
            }
        }

        private fun constantString(
            expression: KtExpression?,
            visiting: MutableSet<KtExpression> = HashSet(),
        ): String? {
            if (expression == null) return null
            if (!visiting.add(expression)) return null
            try {
                return when (expression) {
                    is KtStringTemplateExpression -> {
                        val entries = expression.entries
                        if (entries.isEmpty()) return ""
                        if (entries.any { it !is KtLiteralStringTemplateEntry }) return null
                        entries.joinToString("") { it.text }
                    }
                    is KtParenthesizedExpression -> constantString(expression.expression, visiting)
                    is KtNameReferenceExpression -> {
                        val declaration = findDeclaration(expression.getReferencedName(), expression)
                        val init = (declaration as? KtProperty)?.initializer
                        constantString(init, visiting)
                    }
                    else -> null
                }
            } finally {
                visiting.remove(expression)
            }
        }

        private fun intLiteralValue(expression: KtExpression?): Int? {
            val text = expression?.text?.trim()?.replace("_", "") ?: return null
            val normalized = if (text.startsWith("0x") || text.startsWith("0X")) {
                text.drop(2)
            } else {
                text
            }
            val radix = if (text.startsWith("0x") || text.startsWith("0X")) 16 else 10
            if (!normalized.matches(Regex("[0-9a-fA-F]+"))) return null
            return normalized.toIntOrNull(radix)
        }

        private fun calleeName(call: KtCallExpression): String? =
            call.calleeExpression?.text

        private fun report(
            ruleId: String,
            element: KtExpression,
            line: Int,
            cause: String,
            remediation: String,
        ) {
            val key = "$ruleId:$line:$cause"
            if (!seenLines.add(key)) return
            val enclosing = element.parents
                .filterIsInstance<KtNamedFunction>()
                .firstOrNull()
                ?.name
                ?: element.parents
                    .filterIsInstance<KtClass>()
                    .firstOrNull()
                    ?.name
                ?: "<top-level>"
            findings += HexConversionFinding(
                ruleId = ruleId,
                module = module,
                sourceSet = sourceSet,
                file = relPath,
                line = line,
                enclosingSymbol = enclosing,
                cause = cause,
                ownershipPath = module,
                remediation = remediation,
            )
        }

        private fun KtExpression.textOffsetLine(): Int {
            val text = file.text
            val offset = this.textRange.startOffset.coerceIn(0, text.length)
            var line = 1
            var index = 0
            while (index < offset) {
                if (text[index] == '\n') line++
                index++
            }
            return line
        }
    }
}
