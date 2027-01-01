package network.columba.app.viewmodel

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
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
import network.columba.app.data.repository.Announce
import network.columba.app.data.repository.AnnounceRepository
import network.columba.app.data.util.HashUtils
import network.columba.app.rns.api.RnsCore
import network.columba.app.rns.api.RnsTransportAdmin
import network.columba.app.util.LxstDestination

/**
 * The peer-search pipeline shared by "New message" and "New call": name type-ahead and
 * direct 32-char hex resolution against the local announce database, plus a bounded
 * network path search when nothing matches locally.
 *
 * One instance per flow VM, parameterized by [PeerSearchTarget]; superseded queries
 * never publish results thanks to the staleness guards.
 */
@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class PeerSearchEngine(
    private val scope: CoroutineScope,
    private val announceRepository: AnnounceRepository,
    private val rnsCore: RnsCore,
    private val transportAdmin: RnsTransportAdmin,
    private val target: PeerSearchTarget,
) {
    private val _uiState = MutableStateFlow(PeerSearchUiState())
    val uiState: StateFlow<PeerSearchUiState> = _uiState.asStateFlow()

    private var searchJob: Job? = null
    private var connectedInterfacesJob: Job? = null

    init {
        scope.launch {
            uiState
                .map { it.query }
                .distinctUntilChanged()
                .debounce(QUERY_DEBOUNCE_MS)
                .collectLatest { raw -> route(raw) }
        }
        scope.launch {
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
                queryState = PeerSearchQueryState.Idle,
                connectedInterfaces = null,
            )
        }
    }

    /**
     * Dispatch bounded path requests for the destination hash and its identity-derived
     * destination, then wait for whichever announce lands.
     */
    fun searchNetwork(hash: String) {
        if (!isHashQueryCurrent(hash) || searchJob?.isActive == true) return
        searchJob?.cancel()
        connectedInterfacesJob?.cancel()
        _uiState.update {
            it.copy(
                queryState = PeerSearchQueryState.NetworkRequesting,
                connectedInterfaces = null,
            )
        }
        searchJob =
            scope.launch {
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
    ): PeerSearchQueryState {
        val derivedHash = target.deriveDestinationFromIdentity(hash)
        return coroutineScope {
            val destinations = listOf(hash, derivedHash)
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
                            announceRepository.getAnnounceFlowByAspect(destination, target.resolutionAspect)
                        }.merge()
                        .firstOrNull()
                }
            val outcome =
                select<PeerSearchQueryState> {
                    announce.onAwait { arrived ->
                        if (arrived != null) {
                            when {
                                arrived.destinationHash == hash ->
                                    PeerSearchQueryState.HashResolved(
                                        PeerSearchHashKind.DESTINATION_HASH,
                                        arrived,
                                    )
                                else -> identityResolution(hash, arrived)
                            }
                        } else {
                            val results = pathResults.await()
                            if (results.all { it.isFailure }) {
                                PeerSearchQueryState.NetworkRequestFailed(hash, failureMessage(results))
                            } else {
                                PeerSearchQueryState.HashNotFound(hash, networkSearched = true)
                            }
                        }
                    }
                    allFailed.onAwait { results ->
                        PeerSearchQueryState.NetworkRequestFailed(hash, failureMessage(results))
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
    ): PeerSearchQueryState =
        when {
            completedPathResults == null ->
                PeerSearchQueryState.NetworkRequestFailed(hash, message = null, timedOut = target == PeerSearchTarget.LXMF_DELIVERY)
            completedPathResults.any { it.isSuccess } ->
                PeerSearchQueryState.HashNotFound(hash, networkSearched = true, timedOut = target == PeerSearchTarget.LXMF_DELIVERY)
            else ->
                PeerSearchQueryState.NetworkRequestFailed(hash, failureMessage(completedPathResults))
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
                    publishQueryState(PeerSearchQueryState.Idle)
                }
            }
        }
    }

    private suspend fun resolveHash(normalized: String) {
        val byDestination =
            announceRepository.findAnnounceByDestinationHashAndAspect(normalized, target.resolutionAspect)
        val queryState =
            if (byDestination != null) {
                PeerSearchQueryState.HashResolved(PeerSearchHashKind.DESTINATION_HASH, byDestination)
            } else {
                val byIdentity =
                    announceRepository.findAnnounceByIdentityHash(normalized, target.resolutionAspect)
                if (byIdentity != null) {
                    identityResolution(normalized, byIdentity)
                } else {
                    deliveryIdentityResolution(normalized)
                        ?: deliveryDestinationResolution(normalized)
                        ?: PeerSearchQueryState.HashNotFound(normalized, networkSearched = false)
                }
            }
        if (!isHashQueryCurrent(normalized)) return
        publishQueryState(queryState)
    }

    /**
     * Fallback for telephony searches when the pasted hash is a peer identity: resolve that
     * identity's stored lxmf.delivery announce to the synthesized telephony destination, so a
     * known peer without an lxst.telephony announce resolves instead of appearing unknown.
     */
    private suspend fun deliveryIdentityResolution(identity: String): PeerSearchQueryState? {
        if (target.resolutionAspect != PeerSearchTarget.LXST_TELEPHONY_ASPECT) return null
        val delivery =
            announceRepository.findAnnounceByIdentityHash(
                identity,
                PeerSearchTarget.LXMF_DELIVERY_ASPECT,
            ) ?: return null
        return synthesizedTelephonyResolution(identity, delivery)
    }

    /**
     * Fallback for telephony searches: conversation recents and hashes pasted from a peer
     * that announced via LXMF carry the peer's lxmf.delivery destination hash, which the
     * telephony-only lookups above reject. Resolve such a delivery destination to the peer's
     * identity so the peer can be redialed; null when the hash is not a known delivery
     * destination (or the target is not telephony).
     */
    private suspend fun deliveryDestinationResolution(normalized: String): PeerSearchQueryState? {
        if (target.resolutionAspect != PeerSearchTarget.LXST_TELEPHONY_ASPECT) return null
        val delivery =
            announceRepository.findAnnounceByDestinationHashAndAspect(
                normalized,
                PeerSearchTarget.LXMF_DELIVERY_ASPECT,
            ) ?: return null
        val identity = HashUtils.computeIdentityHash(delivery.publicKey)
        val telephony =
            announceRepository.findAnnounceByIdentityHash(identity, PeerSearchTarget.LXST_TELEPHONY_ASPECT)
        return telephony?.let { identityResolution(identity, it) } ?: synthesizedTelephonyResolution(identity, delivery)
    }

    /**
     * Telephony resolution for a peer whose delivery announce is known but who has no stored
     * lxst.telephony announce: the dial target is the telephony destination derived from the
     * peer's identity, mirroring how a non-telephony announce dials.
     */
    private fun synthesizedTelephonyResolution(identity: String, delivery: Announce) =
        PeerSearchQueryState.HashResolved(
            kind = PeerSearchHashKind.IDENTITY_HASH,
            announce =
                Announce(
                    destinationHash = LxstDestination.telephonyDestinationHashFromNormalizedIdentity(identity),
                    peerName = "",
                    publicKey = delivery.publicKey,
                    appData = null,
                    hops = 0,
                    lastSeenTimestamp = 0L,
                    nodeType = "",
                    aspect = PeerSearchTarget.LXST_TELEPHONY_ASPECT,
                ),
            identityHash = identity,
            lxmfAnnounce = delivery,
        )

    /**
     * Identity-resolved query state: the searched identity hash, plus the identity's LXMF
     * delivery announce when it differs from the resolved announce, so the card can present the
     * identity's icon and name — LXMF is where peers announce them.
     */
    private suspend fun identityResolution(
        identityHash: String,
        resolved: Announce,
    ): PeerSearchQueryState.HashResolved {
        val lxmfAnnounce =
            if (resolved.aspect == PeerSearchTarget.LXMF_DELIVERY_ASPECT) {
                null
            } else {
                announceRepository.findAnnounceByIdentityHash(identityHash, PeerSearchTarget.LXMF_DELIVERY_ASPECT)
            }
        return PeerSearchQueryState.HashResolved(
            kind = PeerSearchHashKind.IDENTITY_HASH,
            announce = resolved,
            identityHash = identityHash,
            lxmfAnnounce = lxmfAnnounce,
        )
    }

    private suspend fun previewByName(query: String) {
        // Fetch up to one row per matching aspect per peer so grouping on the call flow
        // cannot let duplicate aspects consume the distinct-peer preview cap.
        val fetchLimit = MAX_PREVIEW_ROWS * target.nameSearchAspects.size
        announceRepository
            .searchAnnouncesByAspects(query, target.nameSearchAspects, fetchLimit)
            .collect { announces ->
                if (isCurrentNameQuery(query)) {
                    publishQueryState(PeerSearchQueryState.NameMatches(announces))
                }
            }
    }

    private fun publishQueryState(state: PeerSearchQueryState) {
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
            scope.launch {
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

    private fun PeerSearchQueryState.showsReachabilityHelp(): Boolean =
        when (this) {
            is PeerSearchQueryState.NameMatches -> announces.isEmpty()
            is PeerSearchQueryState.HashNotFound,
            is PeerSearchQueryState.NetworkRequestFailed,
            -> true
            PeerSearchQueryState.Idle,
            PeerSearchQueryState.NetworkRequesting,
            is PeerSearchQueryState.HashResolved,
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

    private suspend fun loadConnectedInterfaces(): List<PeerSearchConnectedInterface>? {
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
                    PeerSearchConnectedInterface(name, type)
                }.distinct()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Connected interface snapshot unavailable", e)
            null
        }
    }

    internal companion object {
        const val MAX_PREVIEW_ROWS = 8

        private const val TAG = "PeerSearchEngine"
        private const val QUERY_DEBOUNCE_MS = 200L
        private const val MIN_NAME_QUERY_LENGTH = 2
        private const val NETWORK_SEARCH_TIMEOUT_MS = 20_000L
        private const val INTERFACE_SNAPSHOT_TIMEOUT_MS = 2_000L
        private const val INTERFACE_STATUS_REFRESH_DEBOUNCE_MS = 200L
    }
}
