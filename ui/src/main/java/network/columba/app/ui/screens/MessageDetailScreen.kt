package network.columba.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import network.columba.app.ui.R
import network.columba.app.ui.model.MessageUi
import network.columba.app.domain.model.SignatureStatus
import network.columba.app.ui.theme.OnWarningContainer
import network.columba.app.ui.theme.WarningContainer
import network.columba.app.ui.util.getInterfaceInfo
import network.columba.app.ui.util.getRssiInfo
import network.columba.app.ui.util.getSnrInfo
import network.columba.app.ui.util.resolvedText
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MessageDetailScreen(
    messageId: String,
    onBackClick: () -> Unit,
    // ---- state (collected from the :app ViewModel at the call site) ----
    message: MessageUi? = null,
    // ---- actions (call site forwards to the MessageDetailViewModel) ----
    onLoadMessage: (String) -> Unit = {},
) {
    LaunchedEffect(messageId) {
        onLoadMessage(messageId)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.message_detail_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                        )
                    }
                },
                colors =
                    TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        navigationIconContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ),
            )
        },
    ) { paddingValues ->
        val msg = message
        if (msg == null) {
            // Loading or not found state
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(paddingValues),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.message_detail_loading),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // Timestamp cards
                if (msg.isFromMe) {
                    // Sent messages: show sent time
                    MessageInfoCard(
                        icon = Icons.Default.AccessTime,
                        title = stringResource(R.string.message_detail_sent),
                        content = formatFullTimestamp(msg.timestamp),
                    )
                } else {
                    // Received messages: show received time prominently, sent time as secondary
                    MessageInfoCard(
                        icon = Icons.Default.AccessTime,
                        title = stringResource(R.string.message_detail_received),
                        content = formatFullTimestamp(msg.receivedAt ?: msg.timestamp),
                    )
                    // Show sender's claimed time (may differ if their clock is wrong)
                    MessageInfoCard(
                        icon = Icons.AutoMirrored.Filled.Send,
                        title = stringResource(R.string.message_detail_sent_by_sender),
                        content = formatFullTimestamp(msg.timestamp),
                        subtitle =
                            if (msg.receivedAt != null && msg.receivedAt != msg.timestamp) {
                                stringResource(R.string.message_detail_sender_local_time_note)
                            } else {
                                null
                            },
                    )
                }

                // Status, delivery method, and error cards only apply to sent messages
                if (msg.isFromMe) {
                    // Status card
                    val statusInfo = getStatusInfo(msg.status)
                    MessageInfoCard(
                        icon = statusInfo.icon,
                        iconTint = statusInfo.color,
                        title = stringResource(R.string.message_detail_status),
                        content = statusInfo.text,
                        subtitle = statusInfo.subtitle,
                    )

                    // Delivery method card (only if available)
                    msg.deliveryMethod?.let { method ->
                        val methodInfo = getDeliveryMethodInfo(method, msg.isFromMe)
                        MessageInfoCard(
                            icon = methodInfo.icon,
                            title = stringResource(R.string.message_detail_delivery_method),
                            content = methodInfo.text,
                            subtitle = methodInfo.subtitle,
                        )
                    }

                    // Sent interface card (only if available)
                    msg.sentInterface?.let { interfaceName ->
                        val interfaceInfo = getInterfaceInfo(interfaceName)
                        MessageInfoCard(
                            icon = interfaceInfo.icon,
                            title = stringResource(R.string.message_detail_sent_via),
                            content = interfaceInfo.text,
                            subtitle = interfaceInfo.subtitle,
                        )
                    }

                    // Error card (only if failed and has error message)
                    if (msg.status == "failed" && !msg.errorMessage.isNullOrBlank()) {
                        MessageInfoCard(
                            icon = Icons.Default.Error,
                            iconTint = MaterialTheme.colorScheme.error,
                            title = stringResource(R.string.message_detail_error_details),
                            content = msg.errorMessage ?: "",
                            contentColor = MaterialTheme.colorScheme.error,
                        )
                    }
                } else {
                    // Received message info: delivery method, hop count, receiving interface.

                    msg.signatureStatus?.let { status ->
                        MessageSignatureInfoCard(status)
                    }

                    // Delivery method card. Especially important for propagation-fetched
                    // messages — hop count / interface / signal metrics are all null for
                    // those, so without this card the detail screen renders empty below
                    // the two timestamps.
                    msg.deliveryMethod?.let { method ->
                        val methodInfo = getDeliveryMethodInfo(method, msg.isFromMe)
                        MessageInfoCard(
                            icon = methodInfo.icon,
                            title = stringResource(R.string.message_detail_delivery_method),
                            content = methodInfo.text,
                            subtitle = methodInfo.subtitle,
                        )
                    }

                    // Hop count card (only if available)
                    msg.receivedHopCount?.let { hops ->
                        val hopInfo = getHopCountInfo(hops)
                        MessageInfoCard(
                            icon = Icons.Default.Hub,
                            title = stringResource(R.string.message_detail_hop_count),
                            content = hopInfo.text,
                            subtitle = hopInfo.subtitle,
                        )
                    }

                    // Receiving interface card (only if available)
                    msg.receivedInterface?.let { interfaceName ->
                        val interfaceInfo = getInterfaceInfo(interfaceName)
                        MessageInfoCard(
                            icon = interfaceInfo.icon,
                            title = stringResource(R.string.message_detail_received_via),
                            content = interfaceInfo.text,
                            subtitle = interfaceInfo.subtitle,
                        )
                    }

                    // Signal strength (RSSI) card (only if available)
                    msg.receivedRssi?.let { rssi ->
                        val rssiInfo = getRssiInfo(rssi)
                        MessageInfoCard(
                            icon = rssiInfo.icon,
                            iconTint = rssiInfo.color,
                            title = stringResource(R.string.message_detail_signal_strength),
                            content = rssiInfo.resolvedText(),
                            subtitle = stringResource(rssiInfo.subtitleRes),
                        )
                    }

                    // Signal quality (SNR) card (only if available)
                    msg.receivedSnr?.let { snr ->
                        val snrInfo = getSnrInfo(snr)
                        MessageInfoCard(
                            icon = snrInfo.icon,
                            iconTint = snrInfo.color,
                            title = stringResource(R.string.message_detail_signal_quality),
                            content = snrInfo.resolvedText(),
                            subtitle = stringResource(snrInfo.subtitleRes),
                        )
                    }
                }
            }
        }
    }
}

/** The detail view distinguishes an unavailable key from a failed signature check. */
@Composable
internal fun MessageSignatureInfoCard(status: SignatureStatus) {
    when (status) {
        SignatureStatus.VERIFIED ->
            MessageInfoCard(
                icon = Icons.Default.VerifiedUser,
                title = stringResource(R.string.message_detail_signature_title),
                content = stringResource(R.string.message_detail_signature_verified),
                subtitle = stringResource(R.string.message_detail_signature_verified_detail),
            )
        SignatureStatus.SOURCE_UNKNOWN ->
            MessageInfoCard(
                icon = Icons.Default.Warning,
                iconTint = OnWarningContainer,
                iconContainerColor = WarningContainer,
                title = stringResource(R.string.message_detail_signature_title),
                content = stringResource(R.string.message_detail_signature_unknown),
                subtitle = stringResource(R.string.message_detail_signature_unknown_detail),
            )
        SignatureStatus.INVALID ->
            MessageInfoCard(
                icon = Icons.Default.Error,
                iconTint = MaterialTheme.colorScheme.onErrorContainer,
                iconContainerColor = MaterialTheme.colorScheme.errorContainer,
                title = stringResource(R.string.message_detail_signature_title),
                content = stringResource(R.string.message_detail_signature_invalid),
                subtitle = stringResource(R.string.message_detail_signature_invalid_detail),
                contentColor = MaterialTheme.colorScheme.error,
            )
        SignatureStatus.UNVERIFIED ->
            MessageInfoCard(
                icon = Icons.Default.Warning,
                iconTint = OnWarningContainer,
                iconContainerColor = WarningContainer,
                title = stringResource(R.string.message_detail_signature_title),
                content = stringResource(R.string.message_detail_signature_unverified),
                subtitle = stringResource(R.string.message_detail_signature_unverified_detail),
            )
    }
}

@Composable
private fun MessageInfoCard(
    icon: ImageVector,
    title: String,
    content: String,
    subtitle: String? = null,
    iconTint: Color = MaterialTheme.colorScheme.onPrimaryContainer,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    iconContainerColor: Color = MaterialTheme.colorScheme.primaryContainer,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
            ),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Icon
            Box(
                modifier =
                    Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(iconContainerColor),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(24.dp),
                )
            }

            // Content
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.Medium,
                )

                Text(
                    text = content,
                    style = MaterialTheme.typography.bodyLarge,
                    color = contentColor,
                    fontWeight = FontWeight.Medium,
                )

                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

private data class StatusInfo(
    val icon: ImageVector,
    val color: Color,
    val text: String,
    val subtitle: String,
)

@Composable
private fun getStatusInfo(status: String): StatusInfo =
    when (status) {
        "delivered" ->
            StatusInfo(
                icon = Icons.Default.CheckCircle,
                // Green
                color = Color(0xFF4CAF50),
                text = stringResource(R.string.message_detail_status_delivered),
                subtitle = stringResource(R.string.message_detail_status_delivered_sub),
            )
        "failed" ->
            StatusInfo(
                icon = Icons.Default.Error,
                color = MaterialTheme.colorScheme.error,
                text = stringResource(R.string.message_detail_status_failed),
                subtitle = stringResource(R.string.message_detail_status_failed_sub),
            )
        "pending" ->
            StatusInfo(
                icon = Icons.Default.HourglassEmpty,
                color = MaterialTheme.colorScheme.tertiary,
                text = stringResource(R.string.message_detail_status_pending),
                subtitle = stringResource(R.string.message_detail_status_pending_sub),
            )
        "retrying_propagated", "propagated" ->
            StatusInfo(
                icon = Icons.Default.Hub,
                color = MaterialTheme.colorScheme.primary,
                text = stringResource(
                    if (status == "propagated") R.string.message_status_stored_on_relay else R.string.message_status_sending_to_relay,
                ),
                subtitle = stringResource(R.string.message_detail_unconfirmed),
            )
        "sent" ->
            StatusInfo(
                icon = Icons.AutoMirrored.Filled.Send,
                color = MaterialTheme.colorScheme.primary,
                text = stringResource(R.string.message_detail_sent),
                subtitle = stringResource(R.string.message_detail_status_sent_sub),
            )
        else ->
            StatusInfo(
                icon = Icons.Default.HourglassEmpty,
                color = MaterialTheme.colorScheme.tertiary,
                text = stringResource(R.string.message_detail_unconfirmed),
                subtitle = stringResource(R.string.message_detail_status_pending_sub),
            )
    }

private data class DeliveryMethodInfo(
    val icon: ImageVector,
    val text: String,
    val subtitle: String,
)

@Composable
private fun getDeliveryMethodInfo(method: String, outgoing: Boolean): DeliveryMethodInfo =
    when (method) {
        "opportunistic" ->
            DeliveryMethodInfo(
                icon = Icons.AutoMirrored.Filled.Send,
                text = stringResource(R.string.message_detail_method_opportunistic),
                subtitle = stringResource(R.string.message_detail_method_opportunistic_sub),
            )
        "direct" ->
            DeliveryMethodInfo(
                icon = Icons.Default.Link,
                text = stringResource(R.string.message_detail_direct),
                subtitle = stringResource(R.string.message_detail_method_direct_sub),
            )
        "propagated" ->
            DeliveryMethodInfo(
                icon = Icons.Default.Hub,
                text = stringResource(R.string.message_detail_method_propagated),
                subtitle = stringResource(if (outgoing) R.string.message_detail_relay_method else R.string.message_detail_method_propagated_sub),
            )
        else ->
            DeliveryMethodInfo(
                icon = Icons.AutoMirrored.Filled.Send,
                text = method.replaceFirstChar { it.uppercase() },
                subtitle = stringResource(R.string.message_detail_method_unknown),
            )
    }

private fun formatFullTimestamp(timestamp: Long): String {
    val date = Date(timestamp)
    val format = SimpleDateFormat("MMM dd, yyyy 'at' HH:mm:ss", Locale.getDefault())
    return format.format(date)
}

private data class HopCountInfo(
    val text: String,
    val subtitle: String,
)

@Composable
private fun getHopCountInfo(hops: Int): HopCountInfo =
    when {
        hops < 0 ->
            HopCountInfo(
                text = stringResource(R.string.message_detail_hops_unknown),
                subtitle = stringResource(R.string.message_detail_hops_unavailable),
            )
        hops == 0 ->
            HopCountInfo(
                text = stringResource(R.string.message_detail_direct),
                subtitle = stringResource(R.string.message_detail_hops_direct_sub),
            )
        else ->
            HopCountInfo(
                text = pluralStringResource(R.plurals.message_detail_hops, hops, hops),
                subtitle = pluralStringResource(R.plurals.message_detail_hops_subtitle, hops, hops),
            )
    }
