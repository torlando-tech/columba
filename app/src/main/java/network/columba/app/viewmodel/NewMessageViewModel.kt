package network.columba.app.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import network.columba.app.data.repository.AnnounceRepository
import network.columba.app.rns.api.RnsCore
import network.columba.app.rns.api.RnsTransportAdmin
import network.columba.app.util.LxstDestination
import javax.inject.Inject

/** Backs the "New message" smart field: name type-ahead plus direct hex-hash resolution. */
@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
@HiltViewModel
class NewMessageViewModel
    @Inject
    constructor(
        private val announceRepository: AnnounceRepository,
        private val rnsCore: RnsCore,
        private val transportAdmin: RnsTransportAdmin,
    ) : ViewModel() {
        private val _uiState = MutableStateFlow(NewMessageUiState())
        val uiState: StateFlow<NewMessageUiState> = _uiState.asStateFlow()

        private var searchJob: Job? = null
        private var connectedInterfacesJob: Job? = null

        init {
            viewModelScope.launch {
                uiState
                    .map { it.query }
                    .distinctUntilChanged()
                    .debounce(QUERY_DEBOUNCE_MS)
                    .collectLatest { raw -> route(raw) }
            }
            viewModelScope.launch {
                merge(
                    transportAdmin.interfaceStatusFlow.map { Unit },
                    transportAdmin.interfaceStatusSnapshotFlow.map { Unit },
                    transportAdmin.interfaceStatusChanged,
                ).debounce(INTERFACE_STATUS_REFRESH_DEBOUNCE_MS)
                    .collect {
                        if (_uiState.value.queryState.showsReachabilityHelp()) {
                            refreshConnectedInterfaces()
                        }
                    }
            }
        }

        fun onQueryChange(query: String) {
            searchJob?.cancel()
            connectedInterfacesJob?.cancel()
            _uiState.update {
                it.copy(
                    query = query,
                    queryState = NewMessageQueryState.Idle,
                    connectedInterfaces = null,
                )
            }
        }

        /**
         * Dispatch bounded path requests for the destination hash and its identity-derived
         * LXMF delivery destination, then wait for whichever announce lands.
         */
        fun searchNetwork(hash: String) {
            if (!isHashQueryCurrent(hash)) return
            searchJob?.cancel()
            connectedInterfacesJob?.cancel()
            _uiState.update {
                it.copy(
                    queryState = NewMessageQueryState.NetworkRequesting,
                    connectedInterfaces = null,
                )
            }
            searchJob =
                viewModelScope.launch {
                    var completedPathResults: List<Result<Unit>>? = null
                    val outcome =
                        withTimeoutOrNull(NETWORK_SEARCH_TIMEOUT_MS) {
                            searchNetworkInternal(hash) { results -> completedPathResults = results }
                        } ?: networkSearchTimedOut(hash, completedPathResults)
                    if (!isActive || !isHashQueryCurrent(hash)) return@launch
                    publishQueryState(outcome)
                }
        }

        private suspend fun searchNetworkInternal(
            hash: String,
            onPathResults: (List<Result<Unit>>) -> Unit,
        ): NewMessageQueryState {
            val derivedDeliveryHash = LxstDestination.deliveryDestinationHashFromNormalizedIdentity(hash)
            return coroutineScope {
                val destinations = listOf(hash, derivedDeliveryHash)
                val pathRequests =
                    destinations.map { destination ->
                        async { rnsCore.requestPath(LxstDestination.hexToBytes(destination)) }
                    }
                val pathResults =
                    async {
                        val results = pathRequests.awaitAll()
                        onPathResults(results)
                        results
                    }
                val allFailed =
                    async {
                        val results = pathResults.await()
                        if (results.all { it.isFailure }) results else awaitCancellation()
                    }
                val announce =
                    async {
                        destinations
                            .map { destination ->
                                announceRepository.getLxmfDeliveryAnnounceFlow(destination)
                            }.merge()
                            .firstOrNull()
                    }
                val outcome =
                    select<NewMessageQueryState> {
                        announce.onAwait { arrived ->
                            if (arrived != null) {
                                when {
                                    arrived.destinationHash == hash ->
                                        NewMessageQueryState.HashResolved(
                                            NewMessageHashKind.DESTINATION_HASH,
                                            arrived,
                                        )
                                    else ->
                                        NewMessageQueryState.HashResolved(
                                            NewMessageHashKind.IDENTITY_HASH,
                                            arrived,
                                        )
                                }
                            } else {
                                val results = pathResults.await()
                                if (results.all { it.isFailure }) {
                                    NewMessageQueryState.NetworkRequestFailed(hash, failureMessage(results))
                                } else {
                                    NewMessageQueryState.HashNotFound(hash, networkSearched = true)
                                }
                            }
                        }
                        allFailed.onAwait { results ->
                            NewMessageQueryState.NetworkRequestFailed(hash, failureMessage(results))
                        }
                    }
                announce.cancel()
                allFailed.cancel()
                pathResults.cancel()
                pathRequests.forEach { it.cancel() }
                outcome
            }
        }

        private fun networkSearchTimedOut(
            hash: String,
            completedPathResults: List<Result<Unit>>?,
        ): NewMessageQueryState =
            when {
                completedPathResults == null ->
                    NewMessageQueryState.NetworkRequestFailed(hash, message = null)
                completedPathResults.any { it.isSuccess } ->
                    NewMessageQueryState.HashNotFound(hash, networkSearched = true)
                else ->
                    NewMessageQueryState.NetworkRequestFailed(hash, failureMessage(completedPathResults))
            }

        private fun failureMessage(results: List<Result<Unit>>): String? =
            results.firstNotNullOfOrNull { result ->
                result
                    .exceptionOrNull()
                    ?.takeUnless { it is CancellationException }
                    ?.message
            }

        private suspend fun route(raw: String) {
            val trimmed = raw.trim()
            val normalized = LxstDestination.normalizeHash(trimmed)
            when {
                normalized != null -> resolveHash(normalized)
                trimmed.length >= MIN_NAME_QUERY_LENGTH -> previewByName(trimmed)
                else -> {
                    if (isIdleQueryCurrent()) {
                        publishQueryState(NewMessageQueryState.Idle)
                    }
                }
            }
        }

        private suspend fun resolveHash(normalized: String) {
            val byDestination = announceRepository.findLxmfDeliveryByDestinationHash(normalized)
            val queryState =
                if (byDestination != null) {
                    NewMessageQueryState.HashResolved(NewMessageHashKind.DESTINATION_HASH, byDestination)
                } else {
                    val byIdentity = announceRepository.findLxmfByIdentityHash(normalized)
                    if (byIdentity != null) {
                        NewMessageQueryState.HashResolved(NewMessageHashKind.IDENTITY_HASH, byIdentity)
                    } else {
                        NewMessageQueryState.HashNotFound(normalized, networkSearched = false)
                    }
                }
            if (!isHashQueryCurrent(normalized)) return
            publishQueryState(queryState)
        }

        private suspend fun previewByName(query: String) {
            announceRepository
                .searchLxmfDeliveryAnnounces(query, MAX_PREVIEW_ROWS)
                .collect { announces ->
                    if (isCurrentNameQuery(query)) {
                        publishQueryState(NewMessageQueryState.NameMatches(announces))
                    }
                }
        }

        private fun publishQueryState(state: NewMessageQueryState) {
            val helpVisible = state.showsReachabilityHelp()
            if (!helpVisible) {
                connectedInterfacesJob?.cancel()
            }
            _uiState.update { current ->
                current.copy(
                    queryState = state,
                    connectedInterfaces = if (helpVisible) current.connectedInterfaces else null,
                )
            }
            if (helpVisible) {
                refreshConnectedInterfaces()
            }
        }

        private fun refreshConnectedInterfaces() {
            connectedInterfacesJob?.cancel()
            connectedInterfacesJob =
                viewModelScope.launch {
                    val interfaces = loadConnectedInterfaces()
                    _uiState.update { current ->
                        if (current.queryState.showsReachabilityHelp()) {
                            current.copy(connectedInterfaces = interfaces)
                        } else {
                            current
                        }
                    }
                }
        }

        private fun NewMessageQueryState.showsReachabilityHelp(): Boolean =
            when (this) {
                is NewMessageQueryState.NameMatches -> announces.isEmpty()
                is NewMessageQueryState.HashNotFound,
                is NewMessageQueryState.NetworkRequestFailed,
                -> true
                NewMessageQueryState.Idle,
                NewMessageQueryState.NetworkRequesting,
                is NewMessageQueryState.HashResolved,
                -> false
            }

        private fun isHashQueryCurrent(hash: String): Boolean = LxstDestination.normalizeHash(_uiState.value.query) == hash

        private fun isCurrentNameQuery(query: String): Boolean {
            val current = _uiState.value.query.trim()
            return current == query && LxstDestination.normalizeHash(current) == null
        }

        private fun isIdleQueryCurrent(): Boolean {
            val trimmed = _uiState.value.query.trim()
            return trimmed.length < MIN_NAME_QUERY_LENGTH && LxstDestination.normalizeHash(trimmed) == null
        }

        private suspend fun loadConnectedInterfaces(): List<NewMessageConnectedInterface>? {
            return try {
                val snapshot =
                    withTimeoutOrNull(INTERFACE_SNAPSHOT_TIMEOUT_MS) {
                        transportAdmin.getInterfaceStatusSnapshot()
                    } ?: return null
                snapshot
                    .filter { iface ->
                        iface["online"] == true &&
                            (iface["parent_name"] as? String).isNullOrBlank()
                    }.mapNotNull { iface ->
                        val name =
                            (iface["name"] as? String)?.takeIf { it.isNotBlank() }
                                ?: return@mapNotNull null
                        val type =
                            (iface["interface_class"] as? String)?.takeIf { it.isNotBlank() }
                                ?: (iface["type"] as? String)?.takeIf { it.isNotBlank() }
                                ?: name.substringBefore("[").trim().ifBlank { name }
                        NewMessageConnectedInterface(name, type)
                    }.distinct()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Connected interface snapshot unavailable", e)
                null
            }
        }

        private companion object {
            const val TAG = "NewMessageViewModel"
            const val QUERY_DEBOUNCE_MS = 200L
            const val MIN_NAME_QUERY_LENGTH = 2
            const val MAX_PREVIEW_ROWS = 8
            const val NETWORK_SEARCH_TIMEOUT_MS = 20_000L
            const val INTERFACE_SNAPSHOT_TIMEOUT_MS = 2_000L
            const val INTERFACE_STATUS_REFRESH_DEBOUNCE_MS = 200L
        }
    }
