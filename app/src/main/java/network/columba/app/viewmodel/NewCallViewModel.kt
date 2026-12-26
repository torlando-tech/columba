package network.columba.app.viewmodel

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import network.columba.app.data.repository.Announce
import network.columba.app.data.repository.AnnounceRepository
import network.columba.app.data.repository.CallHistoryRepository
import network.columba.app.data.util.HashUtils
import network.columba.app.rns.api.RnsCore
import network.columba.app.rns.api.RnsTransportAdmin
import network.columba.app.util.LxstDestination
import javax.inject.Inject

internal const val NEW_CALL_QUERY_STATE_KEY = "newCallQuery"

/**
 * Backs the "New call" unified field: name type-ahead plus direct hex-hash resolution,
 * run by the shared [PeerSearchEngine] against the LXST telephony aspect.
 *
 * Call-side deltas over the message flow: name matches are grouped per identity so a
 * peer announcing both aspects appears once, and a call is only placed from the
 * confirmation card — tapping a result confirms the peer, and the not-found card's
 * [callAnyway] asks whether the entered hash is an identity or an LXST destination.
 */
@HiltViewModel
class NewCallViewModel
    @Inject
    constructor(
        private val savedStateHandle: SavedStateHandle,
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

        private val confirmation = MutableStateFlow<Announce?>(null)

        private val _callAnywayPrompt = MutableStateFlow(false)
        val callAnywayPrompt: StateFlow<Boolean> = _callAnywayPrompt.asStateFlow()

        private val _uiState = MutableStateFlow(PeerSearchUiState())
        val uiState: StateFlow<PeerSearchUiState> = _uiState.asStateFlow()

        init {
            viewModelScope.launch {
                combine(engine.uiState, confirmation) { engineState, confirmed ->
                    val queryState =
                        confirmed
                            ?.let { confirmedQueryState(it) }
                            ?: groupedQueryState(engineState.queryState)
                    engineState.copy(queryState = queryState)
                }.collect { _uiState.value = it }
            }
            savedStateHandle.get<String>(NEW_CALL_QUERY_STATE_KEY)?.let { onQueryChange(it) }
        }

        fun onQueryChange(query: String) {
            savedStateHandle[NEW_CALL_QUERY_STATE_KEY] = query
            confirmation.value = null
            engine.onQueryChange(query)
        }

        fun searchNetwork(hash: String) = engine.searchNetwork(hash)

        /**
         * Shows the confirmation card for a tapped name match: LXST telephony announces as
         * destination cards, LXMF delivery representatives as identity cards. Dialing still
         * needs `Start call`.
         */
        fun confirmPeer(announce: Announce) {
            confirmation.value = announce
        }

        /**
         * Opens the identity/destination disambiguation for an unresolvable hash. A bare
         * hash can be either a peer identity (dial the telephony destination derived from
         * it) or an LXST destination (dial it directly), and the two are indistinguishable
         * locally, so dialing must not guess between them.
         */
        fun callAnyway() {
            if (LxstDestination.normalizeHash(engine.uiState.value.query) == null) return
            _callAnywayPrompt.value = true
        }

        /** Confirms the query as a peer identity: dials the telephony destination derived from it. */
        fun callAnywayAsIdentity() {
            _callAnywayPrompt.value = false
            val identity = LxstDestination.normalizeHash(engine.uiState.value.query) ?: return
            confirmation.value =
                Announce(
                    destinationHash = LxstDestination.telephonyDestinationHashFromNormalizedIdentity(identity),
                    peerName = "",
                    publicKey = LxstDestination.hexToBytes(identity),
                    appData = null,
                    hops = 0,
                    lastSeenTimestamp = 0L,
                    nodeType = "",
                    aspect = PeerSearchTarget.LXST_TELEPHONY_ASPECT,
                )
        }

        /** Confirms the query as an LXST destination: dials the hash directly, with no derivation. */
        fun callAnywayAsDestination() {
            _callAnywayPrompt.value = false
            val hash = LxstDestination.normalizeHash(engine.uiState.value.query) ?: return
            confirmation.value =
                Announce(
                    destinationHash = hash,
                    peerName = "",
                    publicKey = LxstDestination.hexToBytes(hash),
                    appData = null,
                    hops = 0,
                    lastSeenTimestamp = 0L,
                    nodeType = "",
                    aspect = PeerSearchTarget.LXST_TELEPHONY_ASPECT,
                )
        }

        /** Dismisses the identity/destination disambiguation without dialing. */
        fun dismissCallAnywayPrompt() {
            _callAnywayPrompt.value = false
        }

        /**
         * Dial target for [announce]: heard LXST announces dial by their destination
         * hash; an lxmf.delivery representative from name search dials the telephony
         * destination derived from its identity.
         */
        fun telephonyDestinationFor(announce: Announce): String =
            if (announce.aspect == PeerSearchTarget.LXST_TELEPHONY_ASPECT) {
                announce.destinationHash
            } else {
                LxstDestination.telephonyDestinationHashFromNormalizedIdentity(
                    HashUtils.computeIdentityHash(announce.publicKey),
                )
            }

        private fun confirmedQueryState(announce: Announce): PeerSearchQueryState =
            if (announce.aspect == PeerSearchTarget.LXST_TELEPHONY_ASPECT) {
                PeerSearchQueryState.HashResolved(PeerSearchHashKind.DESTINATION_HASH, announce)
            } else {
                PeerSearchQueryState.HashResolved(
                    kind = PeerSearchHashKind.IDENTITY_HASH,
                    announce = announce,
                    identityHash = HashUtils.computeIdentityHash(announce.publicKey),
                )
            }

        private fun groupedQueryState(queryState: PeerSearchQueryState): PeerSearchQueryState =
            when (queryState) {
                is PeerSearchQueryState.NameMatches ->
                    PeerSearchQueryState.NameMatches(
                        groupPeers(queryState.announces).take(PeerSearchEngine.MAX_PREVIEW_ROWS),
                    )
                else -> queryState
            }

        /**
         * One row per identity: the representative announce wins by display name
         * (LXMF `peerName` first), then aspect, then recency; named peers rank above
         * unnamed ones.
         */
        private fun groupPeers(announces: List<Announce>): List<Announce> =
            announces
                .groupBy { HashUtils.computeIdentityHash(it.publicKey) }
                .values
                .map { peers -> peers.minWithOrNull(peerRepresentative) }
                .filterNotNull()
                .sortedByDescending { it.peerName.isNotBlank() }

        private val peerRepresentative: Comparator<Announce> =
            compareByDescending<Announce> { it.peerName.isNotBlank() }
                .thenByDescending { it.aspect == PeerSearchTarget.LXMF_DELIVERY_ASPECT }
                .thenByDescending { it.lastSeenTimestamp }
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
