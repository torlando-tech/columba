package network.columba.app.nomadnet

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import network.columba.app.micron.MicronDocument
import network.columba.app.micron.MicronElement
import network.columba.app.micron.MicronParser
import network.columba.app.rns.api.RnsNomadnet
import network.columba.app.util.DestinationHashValidator
import org.json.JSONObject

/**
 * Manages async loading and auto-refresh of Micron partials.
 *
 * Not a ViewModel — owned by [NomadNetBrowserViewModel] and scoped to its lifecycle.
 * Each partial is fetched from the network, parsed, and its state exposed via [states].
 */
class PartialManager(
    private val protocol: RnsNomadnet,
    private val scope: CoroutineScope,
    private val currentNodeHash: () -> String,
    private val formFields: () -> Map<String, String>,
) {
    data class PartialState(
        val url: String,
        val partialId: String?,
        val status: Status,
        val document: MicronDocument?,
        val refreshInterval: Int?,
        val fieldNames: List<String> = emptyList(),
    ) {
        enum class Status { LOADING, LOADED, ERROR }
    }

    companion object {
        private const val TAG = "PartialManager"
        private const val PARTIAL_TIMEOUT_SECONDS = 30f
        private const val MAX_CONCURRENT_FETCHES = 2
        private const val MAX_CONSECUTIVE_ERRORS = 3
        private const val DEFAULT_PATH = "/page/index.mu"

        /**
         * Resolve a NomadNet URL into (nodeHash, path).
         * Shared between PartialManager and NomadNetBrowserViewModel.
         */
        fun resolveNomadNetUrl(
            destination: String,
            currentNodeHash: String,
        ): Pair<String, String> {
            if (destination.contains("@")) {
                return resolveAtSyntax(destination, currentNodeHash)
            }
            return when {
                destination.startsWith(":") ->
                    currentNodeHash to destination.drop(1).ifEmpty { DEFAULT_PATH }
                destination.startsWith("/") ->
                    currentNodeHash to destination
                destination.contains(":") ->
                    resolveColonSyntax(destination, currentNodeHash)
                DestinationHashValidator.isValid(destination) ->
                    destination.lowercase() to DEFAULT_PATH
                else ->
                    currentNodeHash to destination
            }
        }

        private fun resolveAtSyntax(
            destination: String,
            currentNodeHash: String,
        ): Pair<String, String> {
            val afterAt = destination.substringAfter("@")
            val colonIdx = afterAt.indexOf(':')
            return if (colonIdx >= 32) {
                afterAt.substring(0, 32).lowercase() to afterAt.substring(colonIdx + 1).ifEmpty { DEFAULT_PATH }
            } else if (afterAt.length >= 32) {
                val hashPart = afterAt.take(32)
                val pathPart = afterAt.drop(32)
                val path =
                    if (pathPart.startsWith(":")) {
                        pathPart.drop(1).ifEmpty { DEFAULT_PATH }
                    } else {
                        pathPart.ifEmpty { DEFAULT_PATH }
                    }
                hashPart.lowercase() to path
            } else {
                currentNodeHash to destination
            }
        }

        private fun resolveColonSyntax(
            destination: String,
            currentNodeHash: String,
        ): Pair<String, String> {
            val colonIdx = destination.indexOf(':')
            val hashPart = destination.substring(0, colonIdx)
            val pathPart = destination.substring(colonIdx + 1)
            return if (DestinationHashValidator.isValid(hashPart)) {
                hashPart.lowercase() to pathPart.ifEmpty { DEFAULT_PATH }
            } else {
                currentNodeHash to destination
            }
        }
    }

    private val _states = MutableStateFlow<Map<String, PartialState>>(emptyMap())
    val states: StateFlow<Map<String, PartialState>> = _states.asStateFlow()

    private val jobs = java.util.concurrent.ConcurrentHashMap<String, Job>()
    private val fetchSemaphore = Semaphore(MAX_CONCURRENT_FETCHES)

    /**
     * Scan a document for [MicronElement.Partial] elements and begin loading each.
     */
    fun detectAndLoad(document: MicronDocument) {
        for ((lineIndex, line) in document.lines.withIndex()) {
            val partial = line.elements.firstOrNull() as? MicronElement.Partial ?: continue
            val key = partial.partialId?.let { "pid:$it" } ?: "pos:$lineIndex"

            // Reserve the slot atomically before launching, so clear() can never
            // miss a job that's already running but not yet in the map.
            val placeholder = Job()
            if (jobs.putIfAbsent(key, placeholder) == null) {
                _states.update {
                    it + (
                        key to
                            PartialState(
                                url = partial.url,
                                partialId = partial.partialId,
                                status = PartialState.Status.LOADING,
                                document = null,
                                refreshInterval = partial.refreshInterval,
                                fieldNames = partial.fieldNames,
                            )
                    )
                }

                val realJob = scope.launch(Dispatchers.IO) { loadPartial(key, partial) }
                // Replace placeholder with real job; if clear() already removed it,
                // cancel the real job since the partial is no longer needed.
                if (!jobs.replace(key, placeholder, realJob)) {
                    realJob.cancel()
                }
                placeholder.complete()
            }
        }
    }

    /**
     * Reload a specific partial by its pid (triggered by `p:<pid>` links).
     */
    fun reloadPartial(partialId: String) {
        val key = "pid:$partialId"
        val existing = _states.value[key] ?: return

        // Cancel existing job if running
        jobs[key]?.cancel()

        _states.update {
            it + (
                key to
                    existing.copy(
                        status = PartialState.Status.LOADING,
                    )
            )
        }

        jobs[key] =
            scope.launch(Dispatchers.IO) {
                fetchAndUpdate(key, existing.url, existing.refreshInterval, existing.fieldNames)
            }
    }

    /**
     * Cancel all active partial jobs and clear state.
     */
    fun clear() {
        jobs.values.forEach { it.cancel() }
        jobs.clear()
        _states.value = emptyMap()
    }

    private suspend fun loadPartial(
        key: String,
        partial: MicronElement.Partial,
    ) {
        fetchAndUpdate(key, partial.url, partial.refreshInterval, partial.fieldNames)
    }

    private suspend fun fetchAndUpdate(
        key: String,
        url: String,
        refreshInterval: Int?,
        allowedFields: List<String> = emptyList(),
    ) {
        var consecutiveErrors = 0
        try {
            while (true) {
                fetchSemaphore.withPermit {
                    val (nodeHash, path) = resolveNomadNetUrl(url, currentNodeHash())

                    val formDataJson = buildFormDataJson(allowedFields)

                    val result =
                        protocol.requestNomadnetPage(
                            destinationHash = nodeHash,
                            path = path,
                            formDataJson = formDataJson,
                            timeoutSeconds = PARTIAL_TIMEOUT_SECONDS,
                        )

                    result.fold(
                        onSuccess = { pageResult ->
                            consecutiveErrors = 0
                            val doc = MicronParser.parse(pageResult.content)
                            _states.update {
                                it + (
                                    key to
                                        PartialState(
                                            url = url,
                                            partialId = if (key.startsWith("pid:")) key.substringAfter("pid:") else null,
                                            status = PartialState.Status.LOADED,
                                            document = doc,
                                            refreshInterval = refreshInterval,
                                            fieldNames = allowedFields,
                                        )
                                )
                            }
                        },
                        onFailure = { error ->
                            consecutiveErrors++
                            Log.w(TAG, "Partial fetch failed for $url: ${error.message}")
                            _states.update {
                                it + (
                                    key to
                                        PartialState(
                                            url = url,
                                            partialId = if (key.startsWith("pid:")) key.substringAfter("pid:") else null,
                                            status = PartialState.Status.ERROR,
                                            document = null,
                                            refreshInterval = refreshInterval,
                                            fieldNames = allowedFields,
                                        )
                                )
                            }
                        },
                    )
                }

                // If no refresh interval, we're done
                if (refreshInterval == null) return
                // Stop retrying after too many consecutive failures
                if (consecutiveErrors >= MAX_CONSECUTIVE_ERRORS) {
                    Log.w(TAG, "Partial $url: $consecutiveErrors consecutive errors, stopping refresh")
                    return
                }
                delay((refreshInterval * 1000L).coerceAtLeast(1_000L))
            }
        } catch (_: kotlinx.coroutines.CancellationException) {
            // Normal cancellation from clear() or navigation
        } catch (e: Exception) {
            Log.e(TAG, "Partial load error for $url", e)
            _states.update {
                it + (
                    key to
                        PartialState(
                            url = url,
                            partialId = if (key.startsWith("pid:")) key.substringAfter("pid:") else null,
                            status = PartialState.Status.ERROR,
                            document = null,
                            refreshInterval = refreshInterval,
                            fieldNames = allowedFields,
                        )
                )
            }
        }
    }

    private fun buildFormDataJson(allowedFields: List<String>): String? {
        val filtered = filterDeclaredFormFields(formFields(), allowedFields)
        if (filtered.isEmpty()) return null
        val json = JSONObject()
        for ((k, v) in filtered) {
            json.put(k, v)
        }
        return json.toString()
    }
}

/**
 * Match NomadNet TUI: only forward the form fields a partial explicitly declares.
 *
 * `"*"` means every field; an empty declaration means no fields (NomadNet's
 * `partial` markup omits field names unless the author listed them). Sending
 * undeclared fields leaks form state the page never asked for, and upstream
 * Node.py keys its response on exactly the declared names.
 */
internal fun filterDeclaredFormFields(
    available: Map<String, String>,
    declaredFields: List<String>,
): Map<String, String> =
    when {
        "*" in declaredFields -> available
        declaredFields.isEmpty() -> emptyMap()
        else -> available.filterKeys { it in declaredFields }
    }
