package network.columba.app.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import network.columba.app.data.repository.AnnounceRepository
import network.columba.app.data.repository.CallHistoryRepository
import network.columba.app.rns.api.RnsCore
import network.columba.app.rns.api.RnsTransportAdmin
import network.columba.app.util.LxstDestination
import javax.inject.Inject

/**
 * Backs the "New call" unified field: name type-ahead plus direct hex-hash resolution,
 * run by the shared [PeerSearchEngine] against the LXST telephony aspect.
 */
@HiltViewModel
class NewCallViewModel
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
                PeerSearchTarget.LXST_TELEPHONY,
            )

        val uiState: StateFlow<PeerSearchUiState> = engine.uiState

        fun onQueryChange(query: String) = engine.onQueryChange(query)

        fun searchNetwork(hash: String) = engine.searchNetwork(hash)
    }

/**
 * Backs the "New call" recents: surfaces the most recently called
 * destinations so redialing does not require re-entering a hash.
 *
 * Note the history column `remoteIdentityHash` carries the dialed
 * destination hash for outgoing attempts (lxmf.delivery when dialed from a
 * contact, lxst.telephony from the new-call flow) but the caller's identity
 * hash for incoming ones, so rows are deduplicated per peer by mapping
 * derivable destination hashes back to the incoming identity.
 */
@HiltViewModel
class NewCallPickerViewModel
    @Inject
    constructor(
        private val callHistoryRepository: CallHistoryRepository,
    ) : ViewModel() {
        val recentDestinations: StateFlow<List<NewCallRecentDestination>> =
            callHistoryRepository
                .observeHistory()
                .map { records ->
                    val sorted = records.sortedByDescending { it.attemptedAt }
                    // Incoming rows carry the caller's identity hash; outgoing
                    // rows carry the dialed destination. Map every destination
                    // derivable from a known incoming identity back onto that
                    // identity so both sides of one peer merge into one chip.
                    val identityByDestination = buildMap {
                        sorted.forEach { record ->
                            if (!record.direction.equals("OUTGOING", ignoreCase = true)) {
                                val identity = record.remoteIdentityHash
                                put(identity, identity)
                                LxstDestination.telephonyDestinationHashFromIdentity(identity)
                                    ?.let { put(it, identity) }
                                LxstDestination.deliveryDestinationHashFromIdentity(identity)
                                    ?.let { put(it, identity) }
                            }
                        }
                    }
                    sorted
                        .groupBy {
                            identityByDestination[it.remoteIdentityHash] ?: it.remoteIdentityHash
                        }
                        .values
                        .map { group ->
                            val newest = group.first()
                            // Fused announce icon may be present on only one
                            // side of the peer; take it from one row so the
                            // color triple always matches its icon.
                            val iconRow =
                                group.firstOrNull { record ->
                                    record.iconName != null &&
                                        record.iconForegroundColor != null &&
                                        record.iconBackgroundColor != null
                                }
                            NewCallRecentDestination(
                                hash = newest.remoteIdentityHash,
                                label =
                                    newest.displayName
                                        ?: newest.peerDisplayNameSnapshot
                                        ?: "${newest.remoteIdentityHash.take(12)}…",
                                iconName = iconRow?.iconName,
                                iconForegroundColor = iconRow?.iconForegroundColor,
                                iconBackgroundColor = iconRow?.iconBackgroundColor,
                            )
                        }
                        .take(MAX_RECENT_DESTINATIONS)
                }
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

        companion object {
            private const val MAX_RECENT_DESTINATIONS = 4
        }
    }
