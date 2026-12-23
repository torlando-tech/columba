package network.columba.app.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import network.columba.app.data.repository.Announce
import network.columba.app.data.repository.AnnounceRepository
import network.columba.app.rns.api.RnsCore
import network.columba.app.util.LxstDestination
import javax.inject.Inject

/** Backs the "New message" smart field: name type-ahead plus direct hex-hash resolution. */
@OptIn(FlowPreview::class)
@HiltViewModel
class NewMessageViewModel
    @Inject
    constructor(
        private val announceRepository: AnnounceRepository,
        private val rnsCore: RnsCore,
    ) : ViewModel() {
        private val _uiState = MutableStateFlow(NewMessageUiState())
        val uiState: StateFlow<NewMessageUiState> = _uiState.asStateFlow()

        private var searchJob: Job? = null

        init {
            viewModelScope.launch {
                uiState
                    .map { it.query }
                    .distinctUntilChanged()
                    .debounce(QUERY_DEBOUNCE_MS)
                    .collectLatest { raw -> route(raw) }
            }
        }

        fun onQueryChange(query: String) {
            searchJob?.cancel()
            _uiState.update { it.copy(query = query) }
        }

        /** Dispatch a path request for the hash and wait (bounded) for its announce to land. */
        fun searchNetwork(hash: String) {
            searchJob?.cancel()
            _uiState.update { it.copy(queryState = NewMessageQueryState.NetworkRequesting) }
            searchJob =
                viewModelScope.launch {
                    rnsCore
                        .requestPath(LxstDestination.hexToBytes(hash))
                        .onSuccess {
                            val announce =
                                withTimeoutOrNull(ANNOUNCE_WAIT_MS) {
                                    announceRepository
                                        .getAnnounceFlow(hash)
                                        .filterNotNull()
                                        .firstOrNull()
                                } ?: announceRepository.getAnnounce(hash)
                            if (isActive) {
                                publishNetworkResult(hash, announce)
                            }
                        }.onFailure { error ->
                            if (isActive) {
                                _uiState.update {
                                    it.copy(queryState = NewMessageQueryState.NetworkRequestFailed(hash, error.message))
                                }
                            }
                        }
                }
        }

        private fun publishNetworkResult(
            hash: String,
            announce: Announce?,
        ) {
            _uiState.update {
                it.copy(
                    queryState =
                        if (announce != null) {
                            NewMessageQueryState.HashResolved(
                                NewMessageHashKind.DESTINATION_HASH,
                                announce,
                            )
                        } else {
                            NewMessageQueryState.HashNotFound(hash, networkSearched = true)
                        },
                )
            }
        }

        private suspend fun route(raw: String) {
            val trimmed = raw.trim()
            val normalized = LxstDestination.normalizeHash(trimmed)
            when {
                normalized != null -> resolveHash(normalized)
                trimmed.length >= MIN_NAME_QUERY_LENGTH -> previewByName(trimmed)
                else -> _uiState.update { it.copy(queryState = NewMessageQueryState.Idle) }
            }
        }

        private suspend fun resolveHash(normalized: String) {
            val byDestination = announceRepository.getAnnounce(normalized)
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
            _uiState.update { it.copy(queryState = queryState) }
        }

        private suspend fun previewByName(query: String) {
            announceRepository
                .searchAnnounces(query)
                .map { it.take(MAX_PREVIEW_ROWS) }
                .collect { announces ->
                    _uiState.update { it.copy(queryState = NewMessageQueryState.NameMatches(announces)) }
                }
        }

        private companion object {
            const val QUERY_DEBOUNCE_MS = 200L
            const val MIN_NAME_QUERY_LENGTH = 2
            const val MAX_PREVIEW_ROWS = 8
            const val ANNOUNCE_WAIT_MS = 20_000L
        }
    }
