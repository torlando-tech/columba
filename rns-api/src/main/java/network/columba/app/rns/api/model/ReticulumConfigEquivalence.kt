package network.columba.app.rns.api.model

/**
 * Normalization used to decide whether a backend already runs the interface
 * configuration a caller asked for.
 *
 * Only enabled rows are live in either backend. Defaults that produce the same
 * upstream interface are normalized, order is preserved (it is the configured
 * interface priority), and fields that are app-owned/transient or belong to
 * runtime children/discovered interfaces are excluded.
 */
fun ReticulumConfig.effectiveConfiguredInterfaces(): List<InterfaceConfig> =
    enabledInterfaces.effectiveConfiguredInterfaces()

fun List<InterfaceConfig>.effectiveConfiguredInterfaces(): List<InterfaceConfig> =
    filter { it.enabled }.map { it.effectiveConfiguredCopy() }

fun ReticulumConfig.hasEquivalentInterfacesTo(applied: List<InterfaceConfig>): Boolean =
    effectiveConfiguredInterfaces() == applied.effectiveConfiguredInterfaces()

private fun InterfaceConfig.effectiveConfiguredCopy(): InterfaceConfig =
    when (this) {
        is InterfaceConfig.AutoInterface ->
            copy(
                discoveryPort = discoveryPort ?: 29716,
                dataPort = dataPort ?: 42671,
                networkRestriction = NetworkRestriction.ANY,
            )
        is InterfaceConfig.TCPClient ->
            copy(
                // When the proxy is disabled the host/port values are inert.
                socksProxyHost = if (socksProxyEnabled) socksProxyHost else "127.0.0.1",
                socksProxyPort = if (socksProxyEnabled) socksProxyPort else 9050,
                networkRestriction = NetworkRestriction.ANY,
            )
        is InterfaceConfig.TCPServer ->
            copy(networkRestriction = NetworkRestriction.ANY)
        is InterfaceConfig.UDP ->
            copy(networkRestriction = NetworkRestriction.ANY)
        is InterfaceConfig.RNode ->
            copy(
                // App-owned repair identity and the transient Android USB device
                // handle are not part of the configured RNS interface.
                targetDeviceAddress = null,
                usbDeviceId = null,
                networkRestriction = NetworkRestriction.ANY,
            )
        is InterfaceConfig.AndroidBLE ->
            copy(networkRestriction = NetworkRestriction.ANY)
    }
