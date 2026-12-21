package network.columba.app.detekt.architecture

import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtElement
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtNamedDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtQualifiedExpression
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType
import org.jetbrains.kotlin.psi.psiUtil.parents

/**
 * Check the high-rate heard-announce path, including its helpers, before Detekt
 * suppression. Other notifications and the settings UI legitimately read flags
 * independently. Count static read sites, leaving runtime frequency to app tests.
 */
internal object AnnounceNotificationPolicy {
    private const val RULE = "AnnounceNotificationPolicy"
    private const val ENTRY = "notifyAnnounceHeard"
    private val flags = setOf(
        "notificationsEnabledFlow",
        "notificationHeardAnnounceFlow",
        "notificationAnnounceDirectOnlyFlow",
        "notificationAnnounceExcludeTcpFlow",
    )
    private val keys = setOf(
        "NOTIFICATIONS_ENABLED",
        "NOTIFICATION_HEARD_ANNOUNCE",
        "NOTIFICATION_ANNOUNCE_DIRECT_ONLY",
        "NOTIFICATION_ANNOUNCE_EXCLUDE_TCP",
    )

    private fun KtNamedDeclaration.owner() = parents.filterIsInstance<KtClassOrObject>().firstOrNull()?.name

    private class Index(sources: List<Source>) {
        private val paths = sources.associate { it.file to it.path }
        val declarations = sources.flatMap { source ->
            source.file.collectDescendantsOfType<KtNamedDeclaration>().filter {
                (it is KtNamedFunction && !it.isLocal || it is KtProperty && !it.isLocal) && it.name != null
            }
        }.groupBy { it.name!! }
        private val imports = sources.associate { source ->
            source.file to source.file.importDirectives.mapNotNull {
                val imported = it.importedFqName ?: return@mapNotNull null
                it.importedName?.asString()?.let { name -> name to imported.asString() }
            }.toMap()
        }

        fun name(ref: KtNameReferenceExpression): String {
            val raw = ref.getReferencedName()
            return imports[ref.containingKtFile]?.get(raw)?.substringAfterLast('.') ?: raw
        }

        // Restrict edges to uniquely identifiable project helpers. An unresolved
        // reader cannot satisfy the required snapshot check.
        fun target(ref: KtNameReferenceExpression, from: KtNamedDeclaration): KtNamedDeclaration? {
            val named = declarations[name(ref)] ?: return null
            val call = (ref.parent as? KtCallExpression)?.takeIf { it.calleeExpression == ref }
            // A public snapshot reader can delegate to an overload taking the source flow.
            val candidates = if (call == null || named.size == 1) named else named.filter { candidate ->
                if (candidate !is KtNamedFunction) return@filter true
                val parameters = candidate.valueParameters
                val required = parameters.count { !it.hasDefaultValue() && !it.isVarArg }
                val count = call.valueArguments.size
                count >= required && (count <= parameters.size || parameters.any { it.isVarArg })
            }
            val file = ref.containingKtFile
            val imported = imports[file]?.get(ref.getReferencedName())
            if (imported != null) return candidates.singleOrNull { it.fqName?.asString() == imported }
            candidates.singleOrNull { it.containingKtFile == file && it.owner() == from.owner() }?.let { return it }
            val qualified = (call ?: ref).parent as? KtQualifiedExpression
            if (qualified == null || qualified.selectorExpression != (call ?: ref)) {
                return candidates.singleOrNull { it.owner() == null && it.containingKtFile.packageFqName == file.packageFqName }
            }
            val receiver = qualified.receiverExpression.text.substringAfterLast('.')
            return candidates.singleOrNull { it.owner()?.equals(receiver, ignoreCase = true) == true }
                ?: candidates.singleOrNull { it.owner() == "SettingsRepository" }
                ?: candidates.singleOrNull { it is KtNamedFunction && it.receiverTypeReference != null }
        }

        // A local variable can hide two subscriptions behind one flow reference.
        // Do not count first() on an unrelated receiver or on an already-read value.
        fun readCount(ref: KtNameReferenceExpression): Int {
            val property = ref.parents.filterIsInstance<KtProperty>().firstOrNull() ?: return 1
            if (!property.isLocal) return 1
            fun collected(receiver: KtExpression): Boolean {
                var current = receiver
                while (true) {
                    val next = current.parent as? KtQualifiedExpression ?: return false
                    if (current != next.receiverExpression) return false
                    val call = next.selectorExpression as? KtCallExpression
                    val callee = call?.calleeExpression as? KtNameReferenceExpression
                    if (callee != null && name(callee) in setOf("first", "firstOrNull", "single", "collect")) return true
                    current = next
                }
            }
            val source = ref.parent as? KtQualifiedExpression ?: return 1
            if (collected(source)) return 1
            val uses = property.parent.collectDescendantsOfType<KtNameReferenceExpression>()
                .count { it.getReferencedName() == property.name && collected(it) }
            return maxOf(1, uses)
        }

        fun isAnnounceBuilder(call: KtCallExpression): Boolean {
            val callee = call.calleeExpression as? KtNameReferenceExpression ?: return false
            if (name(callee) != "Builder") return false
            return call.valueArguments.any {
                val arg = it.getArgumentExpression()
                val selector = (arg as? KtQualifiedExpression)?.selectorExpression ?: arg
                arg?.text == "\"announces\"" ||
                    (selector as? KtNameReferenceExpression)?.let(::name) == "CHANNEL_ID_ANNOUNCES"
            }
        }

        fun finding(element: KtElement, owner: String, operation: String, problem: String?): Finding {
            val file = element.containingKtFile
            val line = file.viewProvider.document!!.getLineNumber(element.textOffset) + 1
            return Finding(paths.getValue(file), line, owner, operation, ENTRY, problem, RULE)
        }
    }

    fun scan(sources: List<Source>): List<Finding> {
        val index = Index(sources)
        val entries = index.declarations[ENTRY].orEmpty().filterIsInstance<KtNamedFunction>()
            .filter { it.owner() == "NotificationHelper" }
        val results = mutableListOf<Finding>()
        if (entries.isEmpty()) {
            for (source in sources) {
                val helper = source.file.declarations.filterIsInstance<KtClassOrObject>()
                    .firstOrNull { it.name == "NotificationHelper" } ?: continue
                results += index.finding(
                    helper, "NotificationHelper", ENTRY,
                    "Missing heard-announce entry point. Update the policy check when moving or renaming $ENTRY.",
                )
            }
        }
        val reachable = mutableSetOf<KtNamedDeclaration>()
        for (entry in entries) {
            val reads = mutableListOf<KtNamedDeclaration>()
            val seenKeys = mutableSetOf<String>()
            val stack = mutableSetOf<KtNamedDeclaration>()
            val violations = mutableSetOf<KtNameReferenceExpression>()

            fun visit(declaration: KtNamedDeclaration) {
                if (!stack.add(declaration)) return
                reachable.add(declaration)
                for (ref in declaration.collectDescendantsOfType<KtNameReferenceExpression>()) {
                    val name = index.name(ref)
                    when {
                        name in flags -> violations.add(ref)
                        name in keys -> seenKeys.add(name)
                        name == "data" && ref.isStoreData() -> {
                            repeat(index.readCount(ref)) { reads.add(declaration) }
                        }
                        name in index.declarations -> {
                            val target = index.target(ref, declaration) ?: continue
                            val visits = if (target is KtProperty && target.owner() == "SettingsRepository") {
                                index.readCount(ref)
                            } else {
                                1
                            }
                            repeat(visits) { visit(target) }
                        }
                    }
                }
                stack.remove(declaration)
            }
            visit(entry)
            for (ref in violations) {
                val owner = ref.parents.filterIsInstance<KtNamedDeclaration>()
                    .firstOrNull { it is KtNamedFunction || it is KtProperty && !it.isLocal }?.name ?: ENTRY
                results += index.finding(
                    ref, owner, index.name(ref),
                    "Read the four announce flags together from one SettingsRepository snapshot instead of an individual flow.",
                )
            }
            if (violations.isEmpty()) {
                val missing = keys - seenKeys
                val problem = when {
                    reads.size != 1 -> "Expected one DataStore snapshot for heard announces, found ${reads.size}. Use one policy reader."
                    reads.single().owner() != "SettingsRepository" ->
                        "Read the snapshot in SettingsRepository and pass a coherent policy to NotificationHelper."
                    missing.isNotEmpty() -> "Incomplete announce policy snapshot. Missing ${missing.sorted().joinToString()}."
                    else -> null
                }
                results += index.finding(entry, "NotificationHelper", ENTRY, problem)
            }
        }

        // A new builder must not bypass the reviewed entry point. Channel creation
        // and cancellation use the same identifiers without posting a notification.
        for (source in sources) {
            for (call in source.file.collectDescendantsOfType<KtCallExpression>()) {
                if (!index.isAnnounceBuilder(call)) continue
                val owner = call.parents.filterIsInstance<KtNamedFunction>().firstOrNull()
                if (owner == null || owner !in reachable) {
                    results += index.finding(
                        call, owner?.name ?: "<initializer>", "Builder",
                        "Route announce notifications through NotificationHelper.$ENTRY so the policy is evaluated once.",
                    )
                }
            }
        }
        return results
    }

    private fun KtNameReferenceExpression.isStoreData(): Boolean {
        val access = parent as? KtQualifiedExpression ?: return false
        return access.selectorExpression == this &&
            access.receiverExpression.text.substringAfterLast('.').endsWith("store", ignoreCase = true)
    }
}
