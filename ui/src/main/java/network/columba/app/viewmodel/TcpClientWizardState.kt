package network.columba.app.viewmodel

import network.columba.app.data.model.TcpCommunityServer
import network.columba.app.rns.api.model.InterfaceMode
import network.columba.app.rns.api.model.NetworkRestriction

enum class TcpClientWizardStep {
    SERVER_SELECTION,
    REVIEW_CONFIGURE,
}

/**
 * State for the TCP Client setup wizard.
 */
@androidx.compose.runtime.Immutable
data class TcpClientWizardState(
    // Wizard navigation
    val currentStep: TcpClientWizardStep = TcpClientWizardStep.SERVER_SELECTION,
    // Edit mode - when non-null, we're editing an existing interface
    val editingInterfaceId: Long? = null,
    // Server selection
    val selectedServer: TcpCommunityServer? = null,
    val isCustomMode: Boolean = false,
    // Configuration fields
    val interfaceName: String = "",
    val targetHost: String = "",
    val targetPort: String = "",
    // IFAC (network_name / passphrase). Auto-populated from interface discovery
    // when the remote side publishes IFAC; remote will refuse packets unless the
    // local interface matches. User-editable for manual entry.
    val networkName: String = "",
    val passphrase: String = "",
    val passphraseVisible: Boolean = false,
    // RNS 1.1.x Bootstrap Interface option
    val bootstrapOnly: Boolean = false,
    // Interface mode (RNS config "mode" key); one of InterfaceMode.value
    val interfaceMode: String = InterfaceMode.FULL.value,
    // KISS-over-TCP framing (software TNC / soundmodem endpoints, not Reticulum servers)
    val kissFraming: Boolean = false,
    // Optional pinned MTU in bytes (RNS fixed_mtu); blank = automatic.
    // Only persists while [kissFraming] is enabled.
    val fixedMtu: String = "",
    // SOCKS5 proxy (Tor/Orbot) settings
    val socksProxyEnabled: Boolean = false,
    val socksProxyHost: String = "127.0.0.1",
    val socksProxyPort: String = "9050",
    // Network transport restriction: "any" | "wifi_only" | "cellular_only"
    val networkRestriction: String = NetworkRestriction.ANY.value,
    // Save state
    val isSaving: Boolean = false,
    val saveError: UiMessage? = null,
    val saveSuccess: Boolean = false,
)
