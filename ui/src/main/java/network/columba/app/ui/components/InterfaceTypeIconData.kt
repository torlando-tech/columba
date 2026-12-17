package network.columba.app.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import network.columba.app.data.model.InterfaceType
import network.columba.app.ui.R

/**
 * Icon + accessibility label pair for an interface type. Returned by [interfaceTypeIconData]
 * so callers that need full control over Icon sizing/tinting can render their own Icon composable.
 */
data class InterfaceTypeIconData(
    val imageVector: ImageVector,
    val contentDescription: String,
)

/**
 * Canonical mapping from [InterfaceType] to icon + accessibility label. This is the single
 * source of truth for "interface type → icon" used by both the announce overlay ([InterfaceTypeIcon])
 * and the Interface Management screen. Returns `null` for [InterfaceType.UNKNOWN] so announce-card
 * callers can short-circuit; screens that must always render an icon should fall back to a neutral
 * glyph when they see `null`.
 */
@Composable
fun interfaceTypeIconData(type: InterfaceType): InterfaceTypeIconData? =
    when (type) {
        InterfaceType.AUTO -> InterfaceTypeIconData(Icons.Default.Wifi, stringResource(R.string.peer_card_iface_wifi))
        InterfaceType.TCP_CLIENT -> InterfaceTypeIconData(Icons.Default.Public, stringResource(R.string.peer_card_iface_internet))
        InterfaceType.TCP_SERVER -> InterfaceTypeIconData(Icons.Default.Public, stringResource(R.string.peer_card_iface_internet))
        InterfaceType.BLE -> InterfaceTypeIconData(Icons.Default.Bluetooth, stringResource(R.string.rnode_wizard_conn_bt))
        InterfaceType.RNODE ->
            InterfaceTypeIconData(
                ImageVector.vectorResource(com.composables.icons.lucide.R.drawable.lucide_ic_antenna),
                stringResource(R.string.peer_card_iface_lora_rnode),
            )
        // Hub: same icon used for Transport Node, intentional — the
        // shared-instance interface IS the loopback hub between apps on
        // this device. Material's `Hub` reads "central distribution
        // point" which matches the role.
        InterfaceType.SHARED_INSTANCE ->
            InterfaceTypeIconData(Icons.Default.Hub, stringResource(R.string.peer_card_iface_shared_instance))
        InterfaceType.UNKNOWN -> null
    }
