package network.columba.app.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import network.columba.app.R
import network.columba.app.data.repository.IdentityRepository
import network.columba.app.domain.util.HexCodec
import network.columba.app.repository.SettingsRepository
import network.columba.app.rns.api.RnsCore
import network.columba.app.rns.api.RnsLxmf
import network.columba.app.rns.api.model.Identity
import network.columba.app.rns.api.model.NetworkStatus
import network.columba.app.util.IdentityQrCodeUtils
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * UI state for identity-dependent surfaces (QR dialog, My Identity, onboarding).
 *
 * Identity hashes come from app-level Room state and are available immediately;
 * the public key and QR payload require a running RNS stack, so [Ready] is only
 * emitted once both sources agree on the same identity. There is deliberately
 * no retry window: the load waits for the stack's READY event and fetches once.
 */
sealed interface IdentityUiState {
    /** An identity row exists; waiting for the stack to become ready. */
    data object Loading : IdentityUiState

    /**
     * No active identity exists. [IdentityViewModel] requests unlock routing via
     * `needsIdentityUnlock`; surfaces must render nothing identity-related.
     */
    data object NoIdentity : IdentityUiState

    data class Ready(
        val identityHash: String,
        val destinationHash: String,
        val publicKey: ByteArray,
        val qrCodeData: String,
    ) : IdentityUiState {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Ready) return false
            return identityHash == other.identityHash &&
                destinationHash == other.destinationHash &&
                qrCodeData == other.qrCodeData &&
                publicKey.contentEquals(other.publicKey)
        }

        override fun hashCode(): Int {
            var result = identityHash.hashCode()
            result = 31 * result + destinationHash.hashCode()
            result = 31 * result + qrCodeData.hashCode()
            result = 31 * result + publicKey.contentHashCode()
            return result
        }
    }

    data class Error(val message: UiMessage) : IdentityUiState
}

/**
 * Loads the active identity for QR sharing and the My Identity screen.
 *
 * Replaces the identity flows that used to live in DebugViewModel, which polled
 * the stack on a fixed retry window and fabricated a throwaway identity when the
 * real one was not up yet — the cold-start "Show QR code" did-nothing bug. Here
 * the load is event-driven (Room identity row + stack status), never fabricates
 * identities, and surfaces an honest loading/error state instead. The pipeline
 * keeps watching the stack status, so a later READY re-renders the load and a
 * mismatch or backend error recovers on its own instead of stranding the user.
 */
@HiltViewModel
class IdentityViewModel
    @Inject
    constructor(
        private val identityRepository: IdentityRepository,
        private val settingsRepository: SettingsRepository,
        private val rnsCore: RnsCore,
        private val rnsLxmf: RnsLxmf,
    ) : ViewModel() {
        companion object {
            private const val TAG = "IdentityViewModel"
        }

        private val _uiState = MutableStateFlow<IdentityUiState>(IdentityUiState.Loading)
        val uiState: StateFlow<IdentityUiState> = _uiState.asStateFlow()

        // Bumped by [retry]; the combined pipeline re-renders from the *current*
        // Room row and stack status, so a retry can never carry stale identity
        // data or run as a parallel load that collectLatest cannot cancel.
        private val retryTick = MutableStateFlow(0)

        init {
            viewModelScope.launch {
                // One cancellable pipeline over the two state sources: any change
                // to the Room identity row, the stack status, or a retry request
                // re-renders the UI state. Watching the status flow (instead of
                // `first { READY || ERROR }`) means a later READY recovers from a
                // mismatch/backend error even though the Room row never changed.
                combine(
                    identityRepository.activeIdentity,
                    rnsCore.networkStatus,
                    retryTick,
                ) { entity, status, _ -> entity to status }
                    .catch { e ->
                        Log.e(TAG, "Failed to observe identity sources", e)
                        _uiState.value = backendError(e.message ?: e.toString())
                    }
                    .collectLatest { (entity, status) ->
                        renderLoadInput(entity?.identityHash, entity?.destinationHash, status)
                    }
            }
        }

        /** Re-runs the load through the same cancellable pipeline (QR dialog retry). */
        fun retry() {
            retryTick.update { it + 1 }
        }

        /**
         * Share text for the active identity, or null while identity data is not
         * loaded. Built from the destination hash + public key; the old code had
         * a dead variable here that gated the destination hash on the public key.
         */
        fun shareText(displayName: String): String? {
            val state = _uiState.value as? IdentityUiState.Ready ?: return null
            val destinationHash = HexCodec.decodeStrictOrNull(state.destinationHash) ?: return null
            return IdentityQrCodeUtils.generateShareText(
                displayName = displayName,
                destinationHash = destinationHash,
                publicKey = state.publicKey,
            )
        }

        private suspend fun handleMissingIdentity() {
            // During onboarding a missing identity row is expected (it gets
            // registered while the stack initializes), so only route to the
            // unlock screen once onboarding has completed. A failing flag
            // read defaults to "not complete" — stay Loading rather than
            // risk a false unlock routing.
            val onboardingComplete =
                try {
                    settingsRepository.hasCompletedOnboardingFlow.first()
                } catch (e: Exception) {
                    Log.w(TAG, "Could not read onboarding completion state", e)
                    false
                }
            if (onboardingComplete) {
                settingsRepository.setNeedsIdentityUnlock(true)
                _uiState.value = IdentityUiState.NoIdentity
            } else {
                _uiState.value = IdentityUiState.Loading
            }
        }

        // Takes strings, not the Room entity: the UI layer must not import
        // data.db (ModuleBoundaryArchTest); the repository flow carries the row.
        private suspend fun renderLoadInput(identityHash: String?, destinationHash: String?, status: NetworkStatus) {
            if (identityHash == null || destinationHash == null) {
                handleMissingIdentity()
                return
            }
            when (status) {
                is NetworkStatus.READY -> loadIdentity(identityHash, destinationHash)
                is NetworkStatus.ERROR -> _uiState.value = backendError(status.message)
                // INITIALIZING / CONNECTING / SHUTDOWN — the stack is not up yet.
                else -> _uiState.value = IdentityUiState.Loading
            }
        }

        private suspend fun loadIdentity(identityHash: String, destinationHash: String) {
            _uiState.value = IdentityUiState.Loading
            // READY is guaranteed here: the pipeline only fetches on the READY
            // status, and both backends emit READY only after the delivery
            // identity and destination are registered, so one fetch suffices.
            val identity =
                rnsLxmf.getLxmfIdentity().getOrElse { e ->
                    _uiState.value = backendError(e.message ?: e.toString())
                    return
                }
            _uiState.value = validateIdentity(identityHash, destinationHash, identity)
        }

        private fun validateIdentity(identityHash: String, destinationHash: String, identity: Identity): IdentityUiState {
            // Integrity: never render an identity that is not the one saved in
            // Room. The old fallback fabricated a throwaway identity here, which
            // is why cold-start QR codes showed the wrong hash.
            val stackHashHex = HexCodec.encode(identity.hash)
            if (stackHashHex != identityHash) {
                Log.w(TAG, "Stack identity $stackHashHex does not match saved identity $identityHash")
                return IdentityUiState.Error(UiMessage.Text(R.string.identity_qr_error_mismatch))
            }
            return buildReady(identityHash, destinationHash, identity)
        }

        private fun buildReady(identityHash: String, destinationHash: String, identity: Identity): IdentityUiState {
            // encodeToQrString validates the destination hash (16 bytes) and the
            // public key (64 bytes); a null result means the saved data is invalid.
            val destination = HexCodec.decodeStrictOrNull(destinationHash)
            val qrCodeData = destination?.let { IdentityQrCodeUtils.encodeToQrString(it, identity.publicKey) }
            if (qrCodeData == null) {
                Log.e(
                    TAG,
                    "Cannot build QR for saved identity ${identityHash.take(8)}... " +
                        "(destHash=$destinationHash, publicKey=${identity.publicKey.size}B)",
                )
                return IdentityUiState.Error(UiMessage.Text(R.string.identity_qr_error_invalid))
            }
            Log.d(TAG, "Identity data loaded: ${identityHash.take(8)}...")
            return IdentityUiState.Ready(
                identityHash = identityHash,
                destinationHash = destinationHash,
                publicKey = identity.publicKey,
                qrCodeData = qrCodeData,
            )
        }

        private fun backendError(detail: String): IdentityUiState.Error =
            IdentityUiState.Error(
                UiMessage.Text(R.string.identity_qr_error_backend, listOf(UiMessage.Raw(detail))),
            )
    }
