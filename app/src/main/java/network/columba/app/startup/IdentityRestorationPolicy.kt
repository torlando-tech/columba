package network.columba.app.startup

import network.columba.app.BuildConfig

/**
 * App-side gates for persisted peer and announce identity restoration.
 *
 * Current backend behavior is pinned in the backend implementations:
 * - `PythonRnsCore.restorePeerIdentities` consumes entries via `Identity.remember`.
 * - `PythonRnsCore.restoreAnnounceIdentities` returns the input size without consuming entries.
 * - `NativeRnsBackendImpl.restorePeerIdentities` and
 *   `NativeRnsBackendImpl.restoreAnnounceIdentities` return the input size without consuming
 *   entries.
 *
 * Revisit both backend implementation sites (`PythonRnsCore.kt` and `NativeRnsBackendImpl.kt`)
 * if either backend starts consuming peer or announce entries; the corresponding gate below
 * must then stop skipping that restoration.
 *
 * Unrecognized or future `BuildConfig.RNS_IMPL` values preserve the existing behavior: all
 * restoration paths are enabled.
 */
class IdentityRestorationPolicy(
    val rnsImpl: String = BuildConfig.RNS_IMPL,
) {
    val restoreStartupContacts: Boolean = rnsImpl != IMPL_KOTLIN
    val restoreStartupPeerPages: Boolean = rnsImpl != IMPL_KOTLIN
    val restoreReconfigurationPeers: Boolean = rnsImpl != IMPL_KOTLIN
    val restoreReconfigurationAnnounces: Boolean =
        rnsImpl != IMPL_KOTLIN && rnsImpl != IMPL_PYTHON

    val shouldStartStartupPeerRestoration: Boolean
        get() = restoreStartupContacts || restoreStartupPeerPages

    companion object {
        const val IMPL_KOTLIN = "kotlin"
        const val IMPL_PYTHON = "python"
    }
}
