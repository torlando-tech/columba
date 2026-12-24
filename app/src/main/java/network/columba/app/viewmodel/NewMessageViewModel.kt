package network.columba.app.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import network.columba.app.data.repository.AnnounceRepository
import network.columba.app.rns.api.RnsCore
import network.columba.app.rns.api.RnsTransportAdmin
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

        fun onQueryChange(query: String) = engine.onQueryChange(query)

        fun searchNetwork(hash: String) = engine.searchNetwork(hash)
    }
