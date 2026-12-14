package network.columba.app.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import network.columba.app.ui.R
import network.columba.app.data.model.InterfaceType
import network.columba.app.data.repository.Announce
import network.columba.app.ui.theme.MeshConnected
import network.columba.app.ui.theme.MeshLimited
import network.columba.app.ui.theme.MeshOffline
import network.columba.app.util.formatTimeSince

/**
 * Shared peer card component used by the Announce Stream.
 */
@OptIn(ExperimentalFoundationApi::class)
@androidx.compose.runtime.Stable
@Composable
fun PeerCard(
    announce: Announce,
    onClick: () -> Unit = {},
    onFavoriteClick: () -> Unit = {},
    onLongPress: () -> Unit = {},
    badgeContent: @Composable () -> Unit = { NodeTypeBadge(nodeType = announce.nodeType) },
) {
    val context = LocalContext.current
    val hapticFeedback = LocalHapticFeedback.current

    Card(
        modifier =
            Modifier
                .fillMaxWidth()
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = {
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                        onLongPress()
                    },
                ),
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
            ),
    ) {
        Box {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
                        .padding(end = 48.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // Profile icon (with identicon fallback)
                ProfileIcon(
                    iconName = announce.iconName,
                    foregroundColor = announce.iconForegroundColor,
                    backgroundColor = announce.iconBackgroundColor,
                    size = 56.dp,
                    fallbackHash = announce.publicKey,
                    modifier = Modifier.align(Alignment.CenterVertically),
                )

                // Peer information
                Column(
                    modifier =
                        Modifier
                            .weight(1f)
                            .align(Alignment.CenterVertically),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    // Peer name
                    Text(
                        text = announce.peerName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )

                    // Destination hash (abbreviated) - use remember to avoid recalculating
                    val abbreviatedHash =
                        remember(announce.destinationHash) {
                            formatHashString(announce.destinationHash)
                        }
                    Text(
                        text = abbreviatedHash,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    // Time since last seen - update adaptively based on how recent it is
                    var timeSinceText by remember { mutableStateOf(formatTimeSince(context, announce.lastSeenTimestamp)) }

                    LaunchedEffect(announce.lastSeenTimestamp) {
                        // Update immediately when timestamp changes
                        timeSinceText = formatTimeSince(context, announce.lastSeenTimestamp)

                        // Adaptive update frequency: more frequent for recent times, less for old ones
                        while (true) {
                            val now = System.currentTimeMillis()
                            val ageMinutes = (now - announce.lastSeenTimestamp) / (60 * 1000)

                            // Update frequency based on age:
                            // - < 1 minute: every second (very fresh, shows seconds)
                            // - < 1 hour: every 30 seconds (fresh data)
                            // - < 24 hours: every minute (still relevant)
                            // - >= 24 hours: every 2 minutes (less critical)
                            val delayMs =
                                when {
                                    ageMinutes < 1 -> 1_000L // 1 second
                                    ageMinutes < 60 -> 30_000L // 30 seconds
                                    ageMinutes < 1440 -> 60_000L // 1 minute
                                    else -> 120_000L // 2 minutes
                                }

                            delay(delayMs)
                            timeSinceText = formatTimeSince(context, announce.lastSeenTimestamp)
                        }
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Default.AccessTime,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = timeSinceText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                // Badge and signal strength indicator
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.align(Alignment.CenterVertically),
                ) {
                    badgeContent()
                    SignalStrengthIndicator(hops = announce.hops)
                }
            }

            // Star button and interface type icon overlay column
            Box(
                modifier =
                    Modifier
                        .matchParentSize()
                        .padding(end = 4.dp, top = 4.dp, bottom = 16.dp),
                contentAlignment = Alignment.TopEnd,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxHeight(),
                ) {
                    StarToggleButton(
                        isStarred = announce.isFavorite,
                        onClick = onFavoriteClick,
                    )
                    // Prefer the raw receiving interface so classifier fixes apply
                    // retroactively; fall back to the canonical cached type when
                    // a backend does not provide a raw interface name.
                    InterfaceHistoryIndicator(announce = announce)
                }
            }
        }
    }
}

/** Current Reticulum path icon plus a compact count of other recent path types. */
@Composable
private fun InterfaceHistoryIndicator(announce: Announce) {
    val rawCurrentType = InterfaceType.fromName(announce.receivingInterface)
    val currentType =
        rawCurrentType.takeUnless { it == InterfaceType.UNKNOWN }
            ?: InterfaceType.fromName(announce.receivingInterfaceType)
    val recentTypes = announce.recentInterfaceTypes + currentType
    val additionalCount = (recentTypes.size - 1).coerceAtLeast(0)
    val accessibilityDescription =
        if (additionalCount == 0) {
            stringResource(R.string.peer_card_path_current, currentType.displayLabel)
        } else {
            pluralStringResource(
                R.plurals.peer_card_path_history,
                additionalCount,
                currentType.displayLabel,
                additionalCount,
            )
        }

    Row(
        modifier = Modifier.clearAndSetSemantics { contentDescription = accessibilityDescription },
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        InterfaceTypeIcon(interfaceType = currentType.storageName)
        if (additionalCount > 0) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
            ) {
                Text(
                    text = "+$additionalCount",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                )
            }
        }
    }
}

@Composable
fun SignalStrengthIndicator(
    hops: Int,
    modifier: Modifier = Modifier,
) {
    // Use remember to avoid recalculating on every recomposition
    val hopsKey = remember(hops) { hops }
    val (strength, color, _) =
        remember(hopsKey) {
            when {
                hopsKey <= 1 -> Triple(3, MeshConnected, "Excellent")
                hopsKey <= 3 -> Triple(2, MeshLimited, "Good")
                else -> Triple(1, MeshOffline, "Weak")
            }
        }

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        // Signal bars
        Row(
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            for (i in 1..3) {
                Box(
                    modifier =
                        Modifier
                            .width(6.dp)
                            .height((8 + i * 6).dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(if (i <= strength) color else Color.LightGray.copy(alpha = 0.3f)),
                )
            }
        }

        // Hop count
        Text(
            text = pluralStringResource(R.plurals.notif_hops, hops, hops),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 10.sp,
        )
    }
}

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

/**
 * Displays an icon representing the network interface type through which an announce was received.
 * Returns early (renders nothing) for unknown or null interface types.
 */
@Composable
fun InterfaceTypeIcon(
    interfaceType: String?,
    modifier: Modifier = Modifier,
) {
    // `InterfaceType.fromName` handles every observed variant: new
    // canonical storage values ("AUTO", "TCP_CLIENT", …), legacy storage
    // values ("AUTO_INTERFACE", "ANDROID_BLE"), AND raw RNS interface
    // toString output ("AutoInterfacePeer[wlan0/fe80::…]", …). Falls
    // through to UNKNOWN for nulls / unrecognized strings, then
    // `interfaceTypeIconData` returns null for UNKNOWN so the icon
    // disappears gracefully without throwing. Previously this used
    // `valueOf` which threw on every non-exact identifier match — every
    // legacy-stored row + every raw runtime string hit the catch and
    // the icon never rendered.
    val type = InterfaceType.fromName(interfaceType)
    val data = interfaceTypeIconData(type) ?: return

    Icon(
        imageVector = data.imageVector,
        contentDescription = data.contentDescription,
        modifier = modifier.size(18.dp),
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
fun NodeTypeBadge(nodeType: String) {
    val (text, color) =
        when (nodeType) {
            "NODE" -> stringResource(R.string.peer_card_node_type_site) to MaterialTheme.colorScheme.tertiary
            "PEER" -> stringResource(R.string.peer_card_node_type_peer) to MaterialTheme.colorScheme.primary
            "PROPAGATION_NODE" -> stringResource(R.string.peer_card_node_type_relay) to MaterialTheme.colorScheme.secondary
            "PHONE" -> stringResource(R.string.peer_card_node_type_phone) to MaterialTheme.colorScheme.error
            // Unknown/future node types: keep protocol terminology rather than
            // silently aliasing to "Site", which is reserved for NomadNet nodes.
            else -> stringResource(R.string.peer_card_node_type_node) to MaterialTheme.colorScheme.tertiary
        }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = color.copy(alpha = 0.15f),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

@Composable
fun OtherBadge() {
    val color = MaterialTheme.colorScheme.outline

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = color.copy(alpha = 0.15f),
    ) {
        Text(
            text = stringResource(R.string.discovered_filter_other),
            style = MaterialTheme.typography.labelSmall,
            color = color,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

/**
 * Format a destination hash string for display.
 */
fun formatHashString(hashString: String): String = hashString
