package network.columba.app.test

import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.data.db.entity.LocalIdentityEntity
import network.columba.app.viewmodel.IdentityUnlockUiState
import network.columba.app.viewmodel.IdentityUnlockViewModel

/**
 * Shared fixtures for the `IdentityUnlockScreen` harness classes (layers A, B and C of
 * `.scratch/ui-extraction-harness/plan-harness.md`), so the semantics goldens, the interaction
 * contract and the reachability classes all render the same screen from one description of its
 * ViewModel seam.
 *
 * The ViewModel fake is strict: every flow the screen collects and every command it can issue is
 * stubbed here, so a screen that starts collecting a new flow or calls a new command fails at once
 * instead of silently rendering a partial state.
 */
object IdentityUnlockTestFixtures {
    /** The 32-hex identity hash of the identity the restored database points at. */
    const val ACTIVE_HASH = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"

    /** A different 32-hex hash, for the fail-closed mismatch path. */
    const val IMPORTED_HASH = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"

    /** The first eight hex characters, which is what the screen renders of a hash. */
    const val ACTIVE_PREFIX = "aaaaaaaa"

    const val IMPORTED_PREFIX = "bbbbbbbb"

    fun identity(
        displayName: String = "Work",
        identityHash: String = ACTIVE_HASH,
    ): LocalIdentityEntity =
        LocalIdentityEntity(
            identityHash = identityHash,
            displayName = displayName,
            destinationHash = "cccccccccccccccccccccccccccccccc",
            filePath = "/data/user/0/network.columba.app/files/identity.$identityHash.identity",
            createdTimestamp = 1_700_000_000L,
            lastUsedTimestamp = 1_700_000_001L,
            isActive = true,
        )

    fun hashMismatch(): IdentityUnlockUiState.HashMismatch =
        IdentityUnlockUiState.HashMismatch(
            importedHash = IMPORTED_HASH,
            activeHash = ACTIVE_HASH,
        )

    fun viewModel(
        state: IdentityUnlockUiState = IdentityUnlockUiState.Idle,
        activeIdentity: LocalIdentityEntity? = null,
        stateFlow: MutableStateFlow<IdentityUnlockUiState> = MutableStateFlow(state),
    ): IdentityUnlockViewModel {
        val viewModel = mockk<IdentityUnlockViewModel>()
        every { viewModel.uiState } returns stateFlow
        every { viewModel.activeIdentity } returns MutableStateFlow(activeIdentity)
        every { viewModel.startFreshRequiresPassword } returns MutableStateFlow(false)
        every { viewModel.cancelHashMismatch() } just Runs
        every { viewModel.dismissError() } just Runs
        every { viewModel.startFresh() } just Runs
        every { viewModel.importIdentityFile(any()) } just Runs
        return viewModel
    }
}
