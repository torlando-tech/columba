package network.columba.app.detekt.architecture

import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.*
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType
import org.jetbrains.kotlin.psi.psiUtil.parents

internal data class Site(
    val element: KtElement,
    val operation: String,
    val ownership: String,
    val violation: String? = null,
)

/** Structural checks shared by Detekt and the full-source, pre-suppression gate. */
internal object PresentationWork {
    private val periodic = setOf("ticker", "scheduleAtFixedRate", "scheduleWithFixedDelay", "fixedRateTimer", "timer", "CountDownTimer")
    private val waits = setOf("delay", "sleep", "postDelayed", "awaitFrame", "withFrameNanos")
    private val inventory = periodic + waits + setOf(
        "stateIn", "shareIn", "launch", "async", "launchIn", "collect", "collectLatest",
        "getEnrichedContacts", "callbackFlow", "collectAsState", "collectAsStateWithLifecycle", "repeatOnLifecycle",
        "observeForever", "addObserver", "registerReceiver", "observeAnnounces", "schedule",
        "repeatWhileVisible", "LaunchedEffect", "DisposableEffect", "produceState", "flow",
    )
    private const val TIMER = "Use structured polling inside repeatOnLifecycle(RESUMED) or repeatWhileVisible."
    private const val HOT = "Expose display state with SharingStarted.WhileSubscribed and a lifecycle-aware collector."
    private val roots = setOf("ViewModel", "AndroidViewModel")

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

    private fun presenterName(name: String?) = name?.endsWith("ViewModel") == true || name?.endsWith("Presenter") == true

    fun scan(sources: List<Source>): List<Finding> {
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
        val helpers = recurringHelpers(sources)
        return sources.flatMap { source ->
            inspect(source.file, presenters, helpers).map { site ->
                val line = source.file.viewProvider.document!!.getLineNumber(site.element.textOffset) + 1
                val scope = site.element.parents.filterIsInstance<KtNamedDeclaration>()
                    .filter { it is KtClassOrObject || it is KtNamedFunction || it is KtProperty }
                    .mapNotNull { it.name }.toList().asReversed().joinToString(".")
                Finding(source.path, line, scope, site.operation, site.ownership, site.violation)
            }
        }
    }

    private fun KtCallExpression.receiver() =
        (parent as? KtQualifiedExpression)?.takeIf { it.selectorExpression == this }?.receiverExpression?.text

    private fun KtCallExpression.resolveHelper(helpers: Map<String, String>): String? {
        if (helpers.isEmpty()) return null
        val raw = calleeExpression?.text ?: return null
        val file = containingKtFile
        helpers["${file.packageFqName}.$raw"]?.let { return it }
        helpers["${receiver()}.$raw"]?.let { return it }
        for (directive in file.importDirectives) {
            val path = directive.importedFqName ?: continue
            if (directive.isAllUnder) helpers["$path.$raw"]?.let { return it }
            if (directive.importedName?.asString() == raw) helpers[path.asString()]?.let { return it }
        }
        return null
    }

    // Follow imported top-level wrappers to a fixed point. Deliberately do not infer
    // arbitrary virtual dispatch from the short name of a method.
    private fun recurringHelpers(sources: List<Source>): Map<String, String> {
        val helpers = mutableMapOf<String, String>()
        val candidates = sources.flatMap { it.file.declarations.filterIsInstance<KtNamedFunction>() }
            .filter { it.annotationEntries.none { a -> a.shortName?.asString() == "Composable" } }
            .associateWith { it.collectDescendantsOfType<KtCallExpression>() }
        for ((function, calls) in candidates) {
            val aliases = function.aliases()
            val fq = function.fqName?.asString() ?: continue
            if (calls.any { call ->
                    val raw = call.calleeExpression?.text
                    val name = aliases[raw] ?: raw
                    (name in periodic || name in waits && call.parents.filterIsInstance<KtLoopExpression>().any { recurring(it, aliases) }) &&
                        owner(call, aliases) == null
                }) helpers[fq] = fq
        }
        val names = mutableSetOf<String>()
        do {
            val size = helpers.size
            helpers.keys.mapTo(names) { it.substringAfterLast('.') }
            for ((function, calls) in candidates) {
                val fq = function.fqName?.asString() ?: continue
                if (fq in helpers) continue
                val aliases = function.aliases()
                for (call in calls) {
                    val raw = call.calleeExpression?.text
                    if ((aliases[raw] ?: raw) !in names || owner(call, aliases) != null) continue
                    val chain = call.resolveHelper(helpers) ?: continue
                    helpers[fq] = "$fq -> $chain"
                    break
                }
            }
        } while (size != helpers.size)
        return helpers
    }

    private fun owner(element: KtElement, aliases: Map<String, String>): String? {
        for (parent in element.parents.filterIsInstance<KtCallExpression>()) {
            val raw = parent.calleeExpression?.text
            when (aliases[raw] ?: raw) {
                "launchIn", "shareIn", "stateIn", "GlobalScope", "rememberCoroutineScope" -> return null
                "launch", "async" -> if (parent.receiver() != null || parent.valueArguments.any {
                        it.text.contains("Job(") || it.text.contains("SupervisorJob(")
                    }) return null
                "repeatWhileVisible" -> return "repeatWhileVisible"
                "repeatOnLifecycle" -> {
                    val state = parent.valueArguments.firstOrNull()?.getArgumentExpression()?.text?.substringAfterLast('.')
                    return if ((aliases[state] ?: state) in setOf("RESUMED", "STARTED")) "repeatOnLifecycle($state)" else null
                }
            }
        }
        return null
    }

    private fun recurring(loop: KtLoopExpression, aliases: Map<String, String>): Boolean {
        val condition = (loop as? KtWhileExpressionBase)?.condition?.text.orEmpty()
        val body = loop.body ?: return false
        val open = condition == "true" || condition.endsWith("isActive")
        val terminal = body.collectDescendantsOfType<KtBreakExpression>().any {
            it.parents.filterIsInstance<KtLoopExpression>().firstOrNull() == loop
        }
        val surrounding = loop.parents.filterIsInstance<KtCallExpression>().map {
            val raw = it.calleeExpression?.text
            aliases[raw] ?: raw
        }
        if (surrounding.any { it == "withTimeout" || it == "withTimeoutOrNull" }) return false
        if (loop is KtForExpression) return loop.loopRange?.text?.contains("generateSequence") == true
        if (!open && ('<' in condition || terminal)) return false
        // Cold call-ownership retries exit on the first successful snapshot.
        return !(terminal && surrounding.firstOrNull() == "flow")
    }

    fun inspect(
        file: KtFile,
        presenters: Set<String> = roots,
        helpers: Map<String, String> = emptyMap(),
    ): List<Site> {
        val aliases = file.aliases()
        val helperNames = helpers.keys.map { it.substringAfterLast('.') }.toSet()
        fun name(call: KtCallExpression): String {
            val raw = call.calleeExpression?.text.orEmpty()
            return aliases[raw] ?: raw
        }
        fun presentation(element: KtElement): Boolean = element.parents.any {
            when (it) {
                is KtClassOrObject -> it.name in presenters || presenterName(it.name) || it.bases().any(presenters::contains)
                is KtNamedFunction -> it.annotationEntries.any { a ->
                    val raw = a.shortName?.asString()
                    (aliases[raw] ?: raw) == "Composable"
                }
                is KtCallExpression -> name(it) in setOf("LaunchedEffect", "produceState")
                else -> false
            }
        }
        val result = mutableListOf<Site>()
        val calls = file.collectDescendantsOfType<KtCallExpression>()
        // Require an auditable consumer of the multi-table contact join. Unknown
        // wrappers and escaped flows fail closed rather than guessing their lifetime.
        fun bounded(source: KtCallExpression, seen: Set<KtNamedFunction> = emptySet()): Boolean {
            var expression: KtExpression = (source.parent as? KtQualifiedExpression)?.takeIf { it.selectorExpression == source } ?: source
            while (true) {
                val parent = expression.parent
                if (parent is KtValueArgument) {
                    val combine = parent.parent.parent as? KtCallExpression ?: return false
                    if (name(combine) != "combine") return false
                    expression = combine
                    continue
                }
                val chain = parent as? KtQualifiedExpression ?: return false
                val next = chain.selectorExpression as? KtCallExpression ?: return false
                when (name(next)) {
                    "map", "distinctUntilChanged", "filter", "onEach", "flowOn" -> expression = chain
                    "first", "firstOrNull", "collectAsStateWithLifecycle" -> return true
                    "stateIn", "shareIn" -> {
                        val strategy = next.valueArguments.firstOrNull { it.getArgumentName()?.asName?.asString() == "started" }
                            ?: next.valueArguments.getOrNull(1)
                        val value = strategy?.getArgumentExpression()
                        val start = (value as? KtQualifiedExpression)?.selectorExpression ?: value
                        return start is KtCallExpression && name(start) == "WhileSubscribed"
                    }
                    "collect", "collectLatest" -> {
                        // Settings presentation is bound by MainActivity for global theme
                        // and recovery work, even when the Settings route is absent.
                        if (source.parents.filterIsInstance<KtClassOrObject>().any { it.name == "SettingsViewModel" }) return false
                        if (owner(next, aliases) != null) {
                            // Shared-instance recovery can stay active without a resumed owner.
                            val lifetime = next.parents.filterIsInstance<KtCallExpression>()
                                .first { name(it) in setOf("repeatWhileVisible", "repeatOnLifecycle") }
                            return name(lifetime) == "repeatOnLifecycle" ||
                                lifetime.valueArguments.all { it.getArgumentExpression() is KtLambdaExpression }
                        }
                        for (outer in next.parents.filterIsInstance<KtCallExpression>()) {
                            when (name(outer)) {
                                "launch", "async" -> if (outer.receiver() != null || outer.valueArguments.any {
                                        it.getArgumentExpression() !is KtLambdaExpression
                                    }) return false
                                "channelFlow", "flow" -> {
                                    val fn = outer.parents.filterIsInstance<KtNamedFunction>().firstOrNull() ?: return false
                                    if (fn.bodyExpression != outer || !fn.hasModifier(KtTokens.PRIVATE_KEYWORD) || fn in seen) return false
                                    val uses = file.collectDescendantsOfType<KtNameReferenceExpression> { it.getReferencedName() == fn.name }
                                    return uses.isNotEmpty() && uses.all {
                                        val call = it.parent as? KtCallExpression
                                        call != null && call.calleeExpression == it && bounded(call, seen + fn)
                                    }
                                }
                                "collectLatest" -> {
                                    val visible = outer.receiver()
                                    val flag = outer.lambdaArguments.singleOrNull()?.getLambdaExpression()?.valueParameters?.singleOrNull()?.name
                                    val branch = next.parents.filterIsInstance<KtIfExpression>().firstOrNull()
                                    return flag != null && branch?.condition?.text == flag && next.parents.any { it == branch.then } &&
                                        outer in branch.parents && file.collectDescendantsOfType<KtProperty>().any {
                                            !it.isVar && it.name == visible && it.initializer?.text == "presentation.visible"
                                        }
                                }
                                else -> return false
                            }
                        }
                        return false
                    }
                    else -> return false
                }
            }
        }
        val functions = file.collectDescendantsOfType<KtNamedFunction>().mapNotNull { it.name }.toSet()
        val properties = file.collectDescendantsOfType<KtProperty>()
        val shared = calls.filter { name(it) in setOf("stateIn", "shareIn") }
            .mapNotNull { it.parents.filterIsInstance<KtProperty>().firstOrNull()?.name }.toSet()
        // A synchronously read flag can own session behavior such as draft routing.
        // Keep those in the inventory for review instead of inferring a UI-only lifetime.
        val flags = properties.filter { it.typeReference?.text == "StateFlow<Boolean>" }
            .mapNotNull { it.name }.toSet()
        val synchronous = file.collectDescendantsOfType<KtDotQualifiedExpression>()
            .filter { it.selectorExpression?.text == "value" }
            .mapNotNull { (it.receiverExpression as? KtNameReferenceExpression)?.getReferencedName() }.toSet().intersect(flags)
        val strategies = properties.filter {
            it.initializer?.text?.substringAfterLast('.') in setOf("Eagerly", "Lazily")
        }.mapNotNull { it.name }.toSet()
        fun reschedules(call: KtCallExpression): Boolean {
            val function = call.parents.filterIsInstance<KtNamedFunction>().firstOrNull() ?: return false
            val argument = call.valueArguments.firstOrNull()?.getArgumentExpression()
            return argument is KtThisExpression || argument?.text == "::" + function.name ||
                call.collectDescendantsOfType<KtCallExpression>().any { name(it) == function.name }
        }

        for (call in calls) {
            val key = name(call)
            val helper = if (key in helperNames) call.resolveHelper(helpers) else null
            if (key !in inventory && helper == null) continue
            if (key != "collectAsState" && !presentation(call)) continue
            val ownership = owner(call, aliases)
            val detached = key in periodic || key == "schedule" && call.valueArguments.size >= 3 ||
                key == "postDelayed" && reschedules(call)
            val property = call.parents.filterIsInstance<KtProperty>().firstOrNull()
            val receiver = call.receiver()
            val propertyIsPrivate = property?.hasModifier(KtTokens.PRIVATE_KEYWORD) == true
            val onViewModel = call.parents.filterIsInstance<KtCallExpression>().any {
                name(it) in setOf("launch", "async") && it.receiver()?.substringAfterLast('.') == "viewModelScope"
            }
            val exposesPrivateFlow = key in setOf("stateIn", "shareIn") && propertyIsPrivate && properties.any {
                !it.hasModifier(KtTokens.PRIVATE_KEYWORD) && it.initializer?.text == property?.name
            }
            val permanentCollector = key in setOf("collect", "collectLatest") && onViewModel &&
                receiver in shared && receiver !in synchronous && ownership == null
            val violation = when {
                key == "collectAsState" -> "Collect UI state with collectAsStateWithLifecycle()."
                key == "getEnrichedContacts" && !bounded(call) ->
                    "Use WhileSubscribed with a screen collector for enriched contacts. Settings has an activity-wide owner."
                permanentCollector -> "A ViewModel collector pins $receiver. Collect display state from the UI or repeatWhileVisible."
                detached || helper != null && ownership == null -> TIMER
                key in setOf("shareIn", "stateIn") && (!propertyIsPrivate || exposesPrivateFlow) &&
                    call.valueArguments.any { arg ->
                        val ref = arg.getArgumentExpression()?.text?.substringAfterLast('.')
                        (aliases[ref] ?: ref) in setOf("Eagerly", "Lazily") || ref in strategies
                    } -> HOT
                else -> null
            }
            val scope = ownership ?: receiver?.takeIf { it.length < 80 && '\n' !in it } ?: "review"
            result.add(Site(call, helper ?: key, scope, violation))
        }
        for (loop in file.collectDescendantsOfType<KtLoopExpression>()) {
            if (!presentation(loop)) continue
            val body = loop.body ?: continue
            val condition = (loop as? KtWhileExpressionBase)?.condition?.text.orEmpty()
            fun timer(call: KtCallExpression) = name(call) in waits &&
                (name(call) !in functions || call.receiver() == "kotlinx.coroutines")
            val timed = body.collectDescendantsOfType<KtCallExpression>().any(::timer) || body is KtCallExpression && timer(body)
            val ownership = owner(loop, aliases)
            val finiteParser = !timed && body.collectDescendantsOfType<KtBreakExpression>().any {
                it.parents.filterIsInstance<KtLoopExpression>().firstOrNull() == loop
            }
            val violation = !finiteParser && (timed || condition == "true" || condition.endsWith("isActive")) &&
                recurring(loop, aliases) && ownership == null
            result.add(Site(loop, "loop", ownership ?: "review", if (violation) TIMER else null))
        }
        return result
    }
}
