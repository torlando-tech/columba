package network.columba.app.viewmodel

// Distilled UI state for MyIdentityScreen (hoist commit): the Settings and
// Debug ViewModels stay :app-resident and the :app call site maps their
// flows into this immutable snapshot.

/**
 * Precomputed state for MyIdentityScreen. `publicKey` is the raw public key
 * bytes (used as the identicon fallback hash); `qrCodeData` is the payload
 * rendered by the QR code views.
 */
data class MyIdentityState(
    val displayName: String = "",
    val defaultDisplayName: String = "",
    val iconName: String? = null,
    val iconForegroundColor: String? = null,
    val iconBackgroundColor: String? = null,
    val identityHash: String? = null,
    val destinationHash: String? = null,
    val publicKey: ByteArray? = null,
    val qrCodeData: String? = null,
)
