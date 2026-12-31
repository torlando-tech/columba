package network.columba.app.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import network.columba.app.data.repository.AnnounceRepository
import network.columba.app.data.repository.IdentityRepository
import network.columba.app.rns.api.RnsCore
import network.columba.app.rns.api.RnsTransportAdmin
import network.columba.app.util.LxstDestination
import javax.inject.Inject

/**
 * Backs the "New message" smart field: name type-ahead plus direct hex-hash resolution,
 * run by the shared [PeerSearchEngine] against the lxmf delivery aspect.
 */
@HiltViewModel
class NewMessageViewModel
    @Inject
    constructor(
        announceRepository: AnnounceRepository,
        rnsCore: RnsCore,
        transportAdmin: RnsTransportAdmin,
        identityRepository: IdentityRepository,
    ) : ViewModel() {
        private val engine =
            PeerSearchEngine(
                viewModelScope,
                announceRepository,
                rnsCore,
                transportAdmin,
                PeerSearchTarget.LXMF_DELIVERY,
            )

        val uiState: StateFlow<PeerSearchUiState> = engine.uiState

        private val _address = MutableStateFlow<String?>(null)
        val address = _address.asStateFlow()

        init {
            viewModelScope.launch {
                var initialized = false
                identityRepository.activeIdentity
                    .map { it?.identityHash to it?.destinationHash }
                    .distinctUntilChanged()
                    .collect { (_, destination) ->
                        if (initialized) engine.onQueryChange("")
                        initialized = true
                        _address.value = destination?.let(LxstDestination::normalizeHash)
                    }
            }
        }

        fun onQueryChange(query: String) = engine.onQueryChange(query)

        fun searchNetwork(hash: String) = engine.searchNetwork(hash)
    }
