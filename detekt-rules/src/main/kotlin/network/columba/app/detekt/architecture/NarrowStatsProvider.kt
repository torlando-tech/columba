package network.columba.app.detekt.architecture

import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtElement
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtNamedDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtParameter
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtQualifiedExpression
import org.jetbrains.kotlin.psi.KtTypeReference
import org.jetbrains.kotlin.psi.KtUserType
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType
import org.jetbrains.kotlin.psi.psiUtil.parents

internal data class NarrowSite(
    val element: KtElement,
    val operation: String,
    val ownership: String,
    val violation: String? = null,
)

/**
 * Providers may expose narrow snapshot/stats/availability calls to presentation
 * code. Full diagnostics (`getDebugInfo`, `getFailedInterfaces`, `debugInfoFlow`)
 * stay behind DebugViewModel and one-shot recovery checks. This rule scans raw
 * PSI before suppressions or baselines, and follows top-level helper wrappers.
 */
internal object NarrowStatsProvider {
    const val RULE = "NarrowStatsProvider"

    private val fullDiagnostics = setOf("getDebugInfo", "getFailedInterfaces", "debugInfoFlow")
    private val diagnosticCallMembers = setOf("getDebugInfo", "getFailedInterfaces")
    private val providerTypes = setOf("RnsTransportAdmin")
    private val backendTypes = setOf("RnsBackend")
    private val diagnosticOwners = setOf("DebugViewModel", "DebugPresenter")
    private val roots = setOf("ViewModel", "AndroidViewModel")
    private val OWNERSHIP = "Recurring UI stats"
    private const val VIOLATION =
        "Use narrow interface snapshot/stats/availability provider calls from presentation code; " +
            "getDebugInfo, getFailedInterfaces, and debugInfoFlow are reserved for DebugViewModel and fresh recovery checks."

    private fun KtElement.aliases() = containingKtFile.importDirectives.mapNotNull { directive ->
        val alias = directive.aliasName ?: return@mapNotNull null
        alias to (directive.importedFqName?.shortName()?.asString() ?: return@mapNotNull null)
    }.toMap()

    private fun KtClassOrObject.bases(): List<String> {
        val aliases = aliases()
        return superTypeListEntries.mapNotNull { entry ->
            val name = (entry.typeReference?.typeElement as? KtUserType)?.referencedName
            aliases[name] ?: name
        }
    }

    private fun presenterName(name: String?) =
        name?.endsWith("ViewModel") == true || name?.endsWith("Presenter") == true

    private fun typeName(ref: KtTypeReference?, aliases: Map<String, String>): String? {
        val raw = ref?.text?.substringBefore("<")?.trim()?.removeSuffix("?")?.substringAfterLast('.') ?: return null
        return aliases[raw] ?: raw
    }

    private enum class BindingKind {
        PROVIDER,
        BACKEND,
    }

    private fun normalizedSegments(expression: KtElement?): List<String> {
        val text = expression?.text?.trim() ?: return emptyList()
        return text
            .replace("?.", ".")
            .replace("!!", "")
            .trim()
            .split('.')
            .map { it.trim() }
            .filter { it.isNotBlank() }
    }

    private fun providerBindings(
        container: KtElement,
        aliases: Map<String, String>,
    ): Pair<Set<String>, Set<String>> {
        val providers = mutableSetOf<String>()
        val backends = mutableSetOf<String>()
        val inferredProperties = mutableListOf<KtProperty>()
        container.collectDescendantsOfType<KtParameter>().forEach { parameter ->
            val name = parameter.name ?: return@forEach
            when (typeName(parameter.typeReference, aliases)) {
                in providerTypes -> providers.add(name)
                in backendTypes -> backends.add(name)
            }
        }
        container.collectDescendantsOfType<KtProperty>().forEach { property ->
            val name = property.name ?: return@forEach
            when (typeName(property.typeReference, aliases)) {
                in providerTypes -> providers.add(name)
                in backendTypes -> backends.add(name)
                null -> if (property.typeReference == null && property.initializer != null) {
                    inferredProperties.add(property)
                }
            }
        }
        var changed = true
        while (changed) {
            changed = false
            for (property in inferredProperties) {
                val name = property.name ?: continue
                if (name in providers || name in backends) continue
                val kind = inferredBindingKind(property.initializer, providers, backends) ?: continue
                when (kind) {
                    BindingKind.PROVIDER -> providers.add(name)
                    BindingKind.BACKEND -> backends.add(name)
                }
                changed = true
            }
        }
        return providers to backends
    }

    private fun inferredBindingKind(
        expression: KtElement?,
        providers: Set<String>,
        backends: Set<String>,
    ): BindingKind? {
        val segments = normalizedSegments(expression)
        val tail = segments.lastOrNull() ?: return null
        return when {
            tail in providers -> BindingKind.PROVIDER
            tail in backends -> BindingKind.BACKEND
            receiverIsProvider(expression, providers, backends) -> BindingKind.PROVIDER
            else -> null
        }
    }

    private fun receiverIsProvider(
        expression: KtElement?,
        providers: Set<String>,
        backends: Set<String>,
    ): Boolean {
        val segments = normalizedSegments(expression)
        val tail = segments.lastOrNull() ?: return false
        if (tail in providers) return true
        if (tail == "transportAdmin" && segments.any { it in backends || it in providers }) return true
        return tail == "transportAdmin" &&
            (segments.size == 1 || segments.dropLast(1).all { it == "this" })
    }

    private fun diagnosticUses(
        container: KtElement,
        providers: Set<String>,
        backends: Set<String>,
    ): List<NarrowSite> {
        val uses = mutableListOf<NarrowSite>()
        container.collectDescendantsOfType<KtNameReferenceExpression>().forEach { reference ->
            val name = reference.getReferencedName()
            if (name !in fullDiagnostics) return@forEach
            val call = (reference.parent as? KtCallExpression)
                .takeIf { it?.calleeExpression == reference && name in diagnosticCallMembers }
            val propertyAccess = (reference.parent as? KtQualifiedExpression)
                .takeIf { it != null && it.selectorExpression == reference && name == "debugInfoFlow" }
            val qualified = when {
                call != null ->
                    (call.parent as? KtQualifiedExpression)?.takeIf { it.selectorExpression == call }
                propertyAccess != null -> propertyAccess
                else -> null
            } ?: return@forEach
            if (!receiverIsProvider(qualified.receiverExpression, providers, backends)) return@forEach
            uses.add(NarrowSite(call ?: reference, name, OWNERSHIP, VIOLATION))
        }
        return uses
    }

    private fun KtCallExpression.resolveHelper(helpers: Map<String, String>): String? {
        if (helpers.isEmpty()) return null
        val raw = calleeExpression?.text ?: return null
        val file = containingKtFile
        val receiver = (parent as? KtQualifiedExpression)
            .takeIf { it?.selectorExpression == this }
            ?.receiverExpression?.text
        helpers["${file.packageFqName}.$raw"]?.let { return it }
        if (receiver != null) helpers["$receiver.$raw"]?.let { return it }
        for (directive in file.importDirectives) {
            val path = directive.importedFqName ?: continue
            if (directive.isAllUnder) helpers["$path.$raw"]?.let { return it }
            if (directive.importedName?.asString() == raw) helpers[path.asString()]?.let { return it }
        }
        return null
    }

    // Follow imported top-level wrappers to a fixed point. Do not infer virtual dispatch.
    private fun diagnosticHelpers(sources: List<Source>): Map<String, String> {
        val helpers = mutableMapOf<String, String>()
        val candidates = sources.flatMap { it.file.declarations.filterIsInstance<KtNamedFunction>() }
            .filter { it.annotationEntries.none { a -> a.shortName?.asString() == "Composable" } }
        val aliasesByFunction = candidates.associateWith { it.aliases() }
        for (function in candidates) {
            val aliases = aliasesByFunction.getValue(function)
            val fq = function.fqName?.asString() ?: continue
            val providers = mutableSetOf<String>()
            val backends = mutableSetOf<String>()
            function.valueParameters.forEach { parameter ->
                val name = parameter.name ?: return@forEach
                when (typeName(parameter.typeReference, aliases)) {
                    in providerTypes -> providers.add(name)
                    in backendTypes -> backends.add(name)
                }
            }
            val uses = diagnosticUses(function, providers, backends)
            if (uses.isNotEmpty()) helpers[fq] = uses.first().operation
        }
        val names = mutableSetOf<String>()
        do {
            val size = helpers.size
            helpers.keys.mapTo(names) { it.substringAfterLast('.') }
            for (function in candidates) {
                val aliases = aliasesByFunction.getValue(function)
                val fq = function.fqName?.asString() ?: continue
                if (fq in helpers) continue
                for (call in function.collectDescendantsOfType<KtCallExpression>()) {
                    val raw = call.calleeExpression?.text
                    if ((aliases[raw] ?: raw) !in names) continue
                    val chain = call.resolveHelper(helpers) ?: continue
                    helpers[fq] = "$fq -> $chain"
                    break
                }
            }
        } while (size != helpers.size)
        return helpers
    }

    private fun inspectPresenters(
        file: KtFile,
        presenters: Set<String>,
        helpers: Map<String, String>,
    ): List<NarrowSite> {
        val aliases = file.aliases()
        val helperNames = helpers.keys.map { it.substringAfterLast('.') }.toSet()
        val sites = mutableListOf<NarrowSite>()
        for (klass in file.collectDescendantsOfType<KtClassOrObject>()) {
            val diagnostic = klass.name in diagnosticOwners
            val presenter = presenterName(klass.name) ||
                klass.bases().any(presenters::contains) ||
                klass.name in presenters
            if (!diagnostic && !presenter) continue
            val (providers, backends) = providerBindings(klass, aliases)
            for (use in diagnosticUses(klass, providers, backends)) {
                val scope = use.element.parents.filterIsInstance<KtNamedDeclaration>()
                    .filter { it is KtClassOrObject || it is KtNamedFunction || it is KtProperty }
                    .mapNotNull { it.name }.toList().asReversed().joinToString(".")
                sites.add(
                    NarrowSite(
                        use.element,
                        use.operation,
                        scope.ifEmpty { klass.name ?: "review" },
                        if (diagnostic) null else VIOLATION,
                    ),
                )
            }
            if (diagnostic) continue
            for (call in klass.collectDescendantsOfType<KtCallExpression>()) {
                val raw = call.calleeExpression?.text ?: continue
                if (raw in fullDiagnostics) continue
                if ((aliases[raw] ?: raw) !in helperNames) continue
                val chain = call.resolveHelper(helpers) ?: continue
                val scope = call.parents.filterIsInstance<KtNamedDeclaration>()
                    .filter { it is KtClassOrObject || it is KtNamedFunction || it is KtProperty }
                    .mapNotNull { it.name }.toList().asReversed().joinToString(".")
                sites.add(
                    NarrowSite(
                        call,
                        "$raw -> $chain",
                        scope.ifEmpty { klass.name ?: "review" },
                        VIOLATION,
                    ),
                )
            }
        }
        return sites
    }

    fun inspect(file: KtFile): List<NarrowSite> {
        val sources = listOf(Source(file.name, file))
        val presenters = presenterNames(sources)
        return inspectPresenters(file, presenters, diagnosticHelpers(sources))
    }

    private fun presenterNames(sources: List<Source>): Set<String> {
        val presenters = roots.toMutableSet()
        val classes = sources.flatMap { it.file.collectDescendantsOfType<KtClassOrObject>() }
        val bases = classes.mapNotNull { klass ->
            klass.name?.let { name ->
                if (presenterName(name)) presenters.add(name)
                name to klass.bases()
            }
        }
        do {
            val previous = presenters.size
            bases.forEach { (name, parents) -> if (parents.any(presenters::contains)) presenters.add(name) }
        } while (previous != presenters.size)
        return presenters
    }

    fun scan(sources: List<Source>): List<Finding> {
        val presenters = presenterNames(sources)
        val helpers = diagnosticHelpers(sources)
        return sources.flatMap { source ->
            inspectPresenters(source.file, presenters, helpers)
                .distinctBy { it.element to it.operation }
                .map { site ->
                    val line = source.file.viewProvider.document!!.getLineNumber(site.element.textOffset) + 1
                    Finding(source.path, line, site.ownership, site.operation, OWNERSHIP, site.violation, RULE)
                }
        }
    }
}
