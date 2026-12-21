package network.columba.app.detekt.architecture

import java.io.File
import network.columba.app.detekt.dump.DumpEnv
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtClass
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtLambdaExpression
import org.jetbrains.kotlin.psi.KtLiteralStringTemplateEntry
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtQualifiedExpression
import org.jetbrains.kotlin.psi.KtSafeQualifiedExpression
import org.jetbrains.kotlin.psi.KtStringTemplateExpression
import org.jetbrains.kotlin.psi.KtTreeVisitorVoid
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType
import org.jetbrains.kotlin.psi.psiUtil.parents

/** One deterministic, repository-relative architecture finding. */
data class BridgeContractFinding(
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

/** One Kotlin-side consumer field declared by a private bridge callback handler. */
data class BridgeFieldConsumer(
    val callbackProperty: String,
    val handler: String,
    val field: String,
    val consumerKind: String,
    val file: String,
    val line: Int,
    val ownershipPath: String,
)

/** One positional callback binding from a Kotlin `callAttr` call site. */
data class BridgeCallbackBinding(
    val callSite: String,
    val argumentIndex: Int,
    val callbackProperty: String,
    val file: String,
    val line: Int,
    val ownershipPath: String,
)

data class BridgeContractInventory(
    val consumers: List<BridgeFieldConsumer>,
    val bindings: List<BridgeCallbackBinding>,
    val findings: List<BridgeContractFinding>,
)

/**
 * Full-source PSI inventory and Kotlin-side rule for the Python/JVM callback
 * boundary.
 *
 * PSI proves field consumers from calls on the handler payload parameter
 * (`dictBytes`, `dictStr`, `dictInt`, direct `announceBytes`/`deliveryBytes`
 * readers, and `dictGet(..).toJava(ByteArray::class.java)`), and binds Python
 * callback parameter positions from Kotlin `callAttr` wiring. Suppression
 * annotations are ignored because this runner reads source PSI directly.
 *
 * `HexDecodedCallbackField` fails when a private callback handler still reads
 * a byte field through the hex-oriented shared `dictBytes` accessor. Shared
 * `dictBytes` semantics are unchanged for any non-callback caller.
 */
object BridgeContractAnalyzer {
    const val HEX_DECODED_CALLBACK_FIELD_RULE = "HexDecodedCallbackField"

    const val KIND_HEX_DECODE = "HEX_DECODE"
    const val KIND_DIRECT_BYTES = "DIRECT_BYTES"
    const val KIND_TEXT = "TEXT"
    const val KIND_SCALAR = "SCALAR"

    private const val REMEDIATION =
        "Use the callback's direct-byte reader or toJava(ByteArray::class.java) for private binary fields."

    private val SKIPPED_SOURCE_SEGMENTS = setOf(
        "test",
        "androidTest",
        "testFixtures",
        "generated",
        "build",
    )
    private val TEXT_READERS = setOf("dictStr")
    private val SCALAR_READERS = setOf("dictInt", "dictLong", "dictDouble", "dictBool")
    private val DIRECT_BYTE_READERS = setOf("announceBytes", "deliveryBytes", "bridgeBytes")

    fun scan(root: File): BridgeContractInventory {
        val absoluteRoot = root.absoluteFile
        val consumers = ArrayList<BridgeFieldConsumer>()
        val bindings = ArrayList<BridgeCallbackBinding>()
        val findings = ArrayList<BridgeContractFinding>()

        absoluteRoot.listFiles { dir -> dir.isDirectory && dir.resolve("build.gradle.kts").isFile }
            ?.sortedBy { it.name }
            ?.forEach { module ->
                val moduleName = module.name
                val srcDir = module.resolve("src")
                if (!srcDir.isDirectory) return@forEach
                srcDir.walkTopDown()
                    .filter { it.isFile && it.extension == "kt" }
                    .sortedBy { it.relativeTo(absoluteRoot).path }
                    .forEach { file ->
                        val relPath = file.relativeTo(absoluteRoot).path
                        val segments = relPath.split('/')
                        if (segments.any { it in SKIPPED_SOURCE_SEGMENTS }) return@forEach
                        val sourceSet = segments.getOrNull(2) ?: "main"
                        val analyzed = analyzeSource(moduleName, sourceSet, relPath, file.readText())
                        consumers += analyzed.first
                        bindings += analyzed.second
                        findings += analyzed.third
                    }
            }

        return BridgeContractInventory(
            consumers = consumers.sortedWith(
                compareBy<BridgeFieldConsumer>(
                    { it.callbackProperty },
                    { it.field },
                    { it.consumerKind },
                    { it.file },
                    { it.line },
                ),
            ),
            bindings = bindings.sortedWith(
                compareBy<BridgeCallbackBinding>(
                    { it.callSite },
                    { it.argumentIndex },
                    { it.callbackProperty },
                    { it.file },
                ),
            ),
            findings = findings.sortedWith(
                compareBy<BridgeContractFinding>(
                    { it.file },
                    { it.line },
                    { it.cause },
                ),
            ),
        )
    }

    fun analyzeSource(
        module: String,
        sourceSet: String,
        relPath: String,
        text: String,
    ): Triple<List<BridgeFieldConsumer>, List<BridgeCallbackBinding>, List<BridgeContractFinding>> {
        val psi = DumpEnv.parse(relPath.substringAfterLast('/'), text)
        val consumers = ArrayList<BridgeFieldConsumer>()
        val bindings = ArrayList<BridgeCallbackBinding>()
        val findings = ArrayList<BridgeContractFinding>()
        val seenConsumers = HashSet<String>()
        val seenFindings = HashSet<String>()
        val seenBindings = HashSet<String>()

        psi.accept(
            object : KtTreeVisitorVoid() {
                override fun visitClass(klass: KtClass) {
                    super.visitClass(klass)
                    if (klass.name == "PythonEventBridge") {
                        analyzeBridgeClass(klass, module, relPath, consumers, findings, seenConsumers, seenFindings)
                    }
                }

                override fun visitCallExpression(expression: KtCallExpression) {
                    super.visitCallExpression(expression)
                    collectBinding(expression, module, relPath, bindings, seenBindings)
                }
            },
        )

        return Triple(consumers, bindings, findings)
    }

    private fun analyzeBridgeClass(
        klass: KtClass,
        module: String,
        relPath: String,
        consumers: MutableList<BridgeFieldConsumer>,
        findings: MutableList<BridgeContractFinding>,
        seenConsumers: MutableSet<String>,
        seenFindings: MutableSet<String>,
    ) {
        val handlerToProperty = LinkedHashMap<String, String>()
        klass.body?.properties.orEmpty().forEach { property ->
            val initializer = property.initializer ?: return@forEach
            val callbackCall = initializer.collectDescendantsOfType<KtCallExpression>()
                .firstOrNull { calleeName(it) == "PyEventCallback" } ?: return@forEach
            val lambda = callbackCall.valueArguments
                .mapNotNull { it.getArgumentExpression() }
                .filterIsInstance<KtLambdaExpression>()
                .firstOrNull() ?: return@forEach
            val handlerCall = lambda.bodyExpression
                ?.collectDescendantsOfType<KtCallExpression>()
                ?.firstOrNull { call ->
                    calleeName(call)?.let { klass.body?.functions?.any { fn -> fn.name == it } } == true
                }
            val handlerName = handlerCall?.let(::calleeName) ?: return@forEach
            property.name?.let { handlerToProperty[handlerName] = it }
        }

        klass.body?.functions.orEmpty().forEach { handler ->
            val handlerName = handler.name ?: return@forEach
            val callbackProperty = handlerToProperty[handlerName] ?: return@forEach
            val payloadName = handler.valueParameters.firstOrNull()?.name ?: "payload"

            handler.accept(
                object : KtTreeVisitorVoid() {
                    override fun visitCallExpression(call: KtCallExpression) {
                        super.visitCallExpression(call)
                        val callee = calleeName(call) ?: return
                        if (callee == "toJava" && isByteArrayConversion(call) && isInsideHandler(call, handler)) {
                            val field = fieldFromDictGetReceiver(call)
                            if (field != null) {
                                recordConsumer(
                                    consumers,
                                    seenConsumers,
                                    callbackProperty,
                                    handlerName,
                                    field,
                                    KIND_DIRECT_BYTES,
                                    relPath,
                                    lineOf(call),
                                    module,
                                )
                            }
                            return
                        }
                        if (!isInsideHandler(call, handler) || !isPayloadCall(call, payloadName)) return
                        val field = literalString(call.valueArguments.firstOrNull()?.getArgumentExpression()) ?: return
                        when (callee) {
                            "dictBytes" -> {
                                recordConsumer(
                                    consumers,
                                    seenConsumers,
                                    callbackProperty,
                                    handlerName,
                                    field,
                                    KIND_HEX_DECODE,
                                    relPath,
                                    lineOf(call),
                                    module,
                                )
                                val key = "$HEX_DECODED_CALLBACK_FIELD_RULE:${lineOf(call)}:$handlerName:$field"
                                if (seenFindings.add(key)) {
                                    findings += BridgeContractFinding(
                                        ruleId = HEX_DECODED_CALLBACK_FIELD_RULE,
                                        module = module,
                                        sourceSet = sourceSetFromPath(relPath),
                                        file = relPath,
                                        line = lineOf(call),
                                        enclosingSymbol = handlerName,
                                        cause = "Private callback field '$field' is decoded through hex-oriented dictBytes",
                                        ownershipPath = module,
                                        remediation = REMEDIATION,
                                    )
                                }
                            }
                            in TEXT_READERS -> recordConsumer(
                                consumers,
                                seenConsumers,
                                callbackProperty,
                                handlerName,
                                field,
                                KIND_TEXT,
                                relPath,
                                lineOf(call),
                                module,
                            )
                            in SCALAR_READERS -> recordConsumer(
                                consumers,
                                seenConsumers,
                                callbackProperty,
                                handlerName,
                                field,
                                KIND_SCALAR,
                                relPath,
                                lineOf(call),
                                module,
                            )
                            in DIRECT_BYTE_READERS -> recordConsumer(
                                consumers,
                                seenConsumers,
                                callbackProperty,
                                handlerName,
                                field,
                                KIND_DIRECT_BYTES,
                                relPath,
                                lineOf(call),
                                module,
                            )
                        }
                    }
                },
            )
        }
    }

    private fun recordConsumer(
        consumers: MutableList<BridgeFieldConsumer>,
        seen: MutableSet<String>,
        callbackProperty: String,
        handler: String,
        field: String,
        kind: String,
        relPath: String,
        line: Int,
        module: String,
    ) {
        val key = "$callbackProperty:$handler:$field:$kind:$line"
        if (!seen.add(key)) return
        consumers += BridgeFieldConsumer(
            callbackProperty = callbackProperty,
            handler = handler,
            field = field,
            consumerKind = kind,
            file = relPath,
            line = line,
            ownershipPath = module,
        )
    }

    private fun collectBinding(
        call: KtCallExpression,
        module: String,
        relPath: String,
        bindings: MutableList<BridgeCallbackBinding>,
        seenBindings: MutableSet<String>,
    ) {
        if (calleeName(call) != "callAttr") return
        val args = call.valueArguments.map { it.getArgumentExpression() }
        val callSite = literalString(args.firstOrNull()) ?: return
        val callbackPositions =
            when (callSite) {
                "register_callbacks" -> 2..minOf(6, args.size - 2)
                "attach_lxmessage_callbacks" -> 1..minOf(3, args.size - 2)
                else -> return
            }
        if (callbackPositions.isEmpty()) return
        val enclosing = call.parents.filterIsInstance<KtNamedFunction>().firstOrNull()?.name
            ?: call.parents.filterIsInstance<KtClass>().firstOrNull()?.name
            ?: "<top-level>"
        callbackPositions.forEach { pythonIndex ->
            val expression = args.getOrNull(pythonIndex + 1) ?: return@forEach
            val property = expressionTerminalName(expression) ?: return@forEach
            if (!property.startsWith("on")) return@forEach
            val key = "$callSite:$pythonIndex:$property"
            if (!seenBindings.add(key)) return@forEach
            bindings += BridgeCallbackBinding(
                callSite = callSite,
                argumentIndex = pythonIndex,
                callbackProperty = property,
                file = relPath,
                line = lineOf(call),
                ownershipPath = "$module:$enclosing",
            )
        }
    }

    private fun expressionTerminalName(expression: KtExpression): String? {
        val candidate = expression as? KtQualifiedExpression
        return when {
            candidate != null -> candidate.selectorExpression?.text?.substringBefore('(')?.trim()
            expression is org.jetbrains.kotlin.psi.KtNameReferenceExpression ->
                expression.getReferencedName()
            else -> expression.text.substringBefore('(').trim().takeIf { it.matches(Regex("\\w+(\\.\\w+)*")) }
                ?.substringAfterLast('.')
        }
    }

    private fun isInsideHandler(
        call: KtCallExpression,
        handler: KtNamedFunction,
    ): Boolean = call.parents.any { it == handler }

    private fun isPayloadCall(
        call: KtCallExpression,
        payloadName: String,
    ): Boolean {
        val qualified = call.parent as? KtDotQualifiedExpression
            ?: call.parent as? KtSafeQualifiedExpression
            ?: return false
        val receiver = qualified.receiverExpression.text
        val selector = qualified.selectorExpression
        return selector == call && receiver == payloadName
    }

    private fun isByteArrayConversion(call: KtCallExpression): Boolean =
        call.valueArguments.any { arg ->
            val text = arg.getArgumentExpression()?.text?.replace(" ", "") ?: ""
            text.contains("ByteArray::class") || text == "byteArrayOf()" || text.contains("ByteArray")
        }

    private fun fieldFromDictGetReceiver(call: KtCallExpression): String? {
        val parent = call.parent as? KtDotQualifiedExpression
            ?: call.parent as? KtSafeQualifiedExpression
            ?: return null
        val receiver = parent.receiverExpression
        val dictGet = receiver.collectDescendantsOfType<KtCallExpression>()
            .firstOrNull { calleeName(it) == "dictGet" }
            ?: return null
        return literalString(dictGet.valueArguments.firstOrNull()?.getArgumentExpression())
    }

    private fun literalString(expression: KtExpression?): String? {
        val template = expression as? KtStringTemplateExpression ?: return null
        val entries = template.entries
        if (entries.any { it !is KtLiteralStringTemplateEntry }) return null
        return entries.joinToString("") { it.text }
    }

    private fun calleeName(call: KtCallExpression): String? =
        call.calleeExpression?.text

    private fun lineOf(element: KtExpression): Int {
        val file = element.containingFile
        val text = file?.text ?: return 0
        val offset = element.textRange.startOffset.coerceIn(0, text.length)
        var line = 1
        var index = 0
        while (index < offset) {
            if (text[index] == '\n') line++
            index++
        }
        return line
    }

    private fun sourceSetFromPath(relPath: String): String =
        relPath.split('/').getOrNull(2) ?: "main"
}
