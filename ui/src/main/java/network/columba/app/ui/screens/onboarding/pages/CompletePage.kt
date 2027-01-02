package network.columba.app.ui.screens.onboarding.pages

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import network.columba.app.ui.R
import network.columba.app.ui.screens.onboarding.OnboardingConnectionStatus
import network.columba.app.ui.screens.onboarding.OnboardingInterfaceType
import network.columba.app.ui.screens.onboarding.OnboardingRetrievalStatus
import network.columba.app.ui.screens.onboarding.OnboardingVerificationStatus

/**
 * Complete page - shows summary and starts messaging.
 */
@Composable
fun CompletePage(
    displayName: String,
    selectedInterfaces: Set<OnboardingInterfaceType>,
    notificationsEnabled: Boolean,
    batteryOptimizationExempt: Boolean,
    isSaving: Boolean,
    onStartMessaging: () -> Unit,
    modifier: Modifier = Modifier,
    checkingEndpoint: String? = null,
    verification: OnboardingVerificationStatus? = null,
    onFinishOnboarding: () -> Unit = {},
    onEditConnections: () -> Unit = {},
    onRetryVerification: () -> Unit = {},
    onAnnounce: () -> Unit = {},
    @Suppress("UnusedParameter")
    identityHash: String? = null,
    @Suppress("UnusedParameter")
    destinationHash: String? = null,
    qrCodeData: String? = null,
    identityQrDialog: @Composable (onDismiss: () -> Unit) -> Unit = { _ -> },
) {
    val context = LocalContext.current
    var showQrDialog by remember { mutableStateOf(false) }
    val hasLoRaSelected = selectedInterfaces.contains(OnboardingInterfaceType.RNODE)
    val anonymousPeer = stringResource(R.string.onboarding_anonymous_peer)

    Column(
        modifier =
            modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Spacer(modifier = Modifier.weight(1f))

        // Success icon
        val checking = isSaving && verification != null && !verification.configured
        val needsReview = verification != null && !verification.configured && !checking
        val connected = verification?.interfaces?.any { it.status == OnboardingConnectionStatus.CONNECTED } == true
        if (checking) {
            CircularProgressIndicator(modifier = Modifier.size(80.dp))
        } else if (!needsReview) {
            Icon(
                imageVector = Icons.Default.CheckCircle,
                contentDescription = null,
                modifier = Modifier.size(80.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
        }

        Spacer(modifier = Modifier.height(24.dp))

        // Title
        Text(
            text =
                when {
                    checking -> stringResource(R.string.onboarding_connecting)
                    needsReview -> stringResource(R.string.onboarding_review_connections)
                    else -> stringResource(R.string.onboarding_complete_title)
                },
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
        )

        Spacer(modifier = Modifier.height(32.dp))

        // Summary card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors =
                CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                ),
        ) {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(R.string.onboarding_complete_summary),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )

                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f),
                )

                SummaryRow(
                    label = stringResource(R.string.onboarding_complete_identity),
                    value = displayName.ifEmpty { anonymousPeer },
                )

                SummaryRow(
                    label = stringResource(R.string.onboarding_complete_networks),
                    value =
                        if (selectedInterfaces.isEmpty()) {
                            stringResource(R.string.onboarding_complete_none)
                        } else {
                            selectedInterfaces.joinToString(", ") { context.getString(it.displayNameRes) }
                        },
                )

                SummaryRow(
                    label = stringResource(R.string.onboarding_complete_notifications),
                    value =
                        if (notificationsEnabled) {
                            stringResource(R.string.onboarding_complete_enabled)
                        } else {
                            stringResource(R.string.onboarding_complete_disabled)
                        },
                    isEnabled = notificationsEnabled,
                )

                SummaryRow(
                    label = stringResource(R.string.onboarding_complete_battery),
                    value =
                        if (batteryOptimizationExempt) {
                            stringResource(R.string.onboarding_complete_unrestricted)
                        } else {
                            stringResource(R.string.onboarding_complete_restricted)
                        },
                    isEnabled = batteryOptimizationExempt,
                )
            }
        }

        Spacer(modifier = Modifier.height(24.dp))

        verification?.let {
            VerificationCard(
                verification = it,
                checking = checking,
                showAnnounce = OnboardingInterfaceType.AUTO in selectedInterfaces,
                onAnnounce = onAnnounce,
            )
            Spacer(modifier = Modifier.height(24.dp))
        }

        // Show QR Code button
        FilledTonalButton(
            onClick = { showQrDialog = true },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            enabled = qrCodeData != null,
        ) {
            Icon(
                imageVector = Icons.Default.QrCode,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(stringResource(R.string.onboarding_complete_show_qr))
        }

        Spacer(modifier = Modifier.height(12.dp))

        // QR code hint
        Text(
            text = stringResource(R.string.onboarding_complete_qr_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )

        Spacer(modifier = Modifier.weight(1f))

        if (checkingEndpoint != null) {
            Text(
                stringResource(R.string.onboarding_checking_server, checkingEndpoint),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(12.dp))
        }

        val showRetry =
            verification?.let {
                it.warning != null ||
                    it.serviceReady == false ||
                    it.interfaces.any { status ->
                        status.status == OnboardingConnectionStatus.ERROR ||
                            status.status == OnboardingConnectionStatus.UNAVAILABLE
                    }
            } == true

        Button(
            onClick = if (verification?.configured == true) onFinishOnboarding else onStartMessaging,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(56.dp),
            shape = RoundedCornerShape(12.dp),
            enabled = !isSaving,
        ) {
            if (isSaving && verification != null) {
                Text(stringResource(if (checking) R.string.onboarding_connecting else R.string.onboarding_finishing))
            } else if (isSaving) {
                CircularProgressIndicator(
                    modifier = Modifier.size(24.dp),
                    color = MaterialTheme.colorScheme.onPrimary,
                    strokeWidth = 2.dp,
                )
            } else {
                Text(
                    text =
                        when {
                            verification?.configured == true -> stringResource(R.string.onboarding_go_to_chats)
                            verification != null -> stringResource(R.string.onboarding_retry_connection)
                            hasLoRaSelected -> stringResource(R.string.onboarding_complete_configure_lora)
                            else -> stringResource(R.string.onboarding_complete_start_messaging)
                        },
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }

        if (verification != null) {
            TextButton(onClick = onEditConnections, enabled = !isSaving) {
                Text(stringResource(R.string.onboarding_change_connections))
            }
            if (!checking && !connected) {
                TextButton(onClick = onFinishOnboarding, enabled = !isSaving) {
                    Text(stringResource(R.string.onboarding_continue_offline))
                }
            }
        }
        if (showRetry && !isSaving && !needsReview) {
            TextButton(onClick = onRetryVerification) {
                Text(stringResource(R.string.onboarding_retry_connection))
            }
        }

        Spacer(modifier = Modifier.height(24.dp))
    }

    // QR Code Dialog
    if (showQrDialog && qrCodeData != null) {
        identityQrDialog { showQrDialog = false }
    }
}

@Composable
private fun VerificationCard(
    verification: OnboardingVerificationStatus,
    checking: Boolean,
    showAnnounce: Boolean,
    onAnnounce: () -> Unit,
) {
    val context = LocalContext.current
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.onboarding_verification_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            VerificationRow(
                label = stringResource(R.string.onboarding_service),
                value =
                    when (verification.serviceReady) {
                        true -> stringResource(R.string.onboarding_service_ready)
                        false -> stringResource(R.string.onboarding_service_not_ready)
                        null -> stringResource(R.string.onboarding_service_unknown)
                    },
            )
            verification.interfaces.forEach { interfaceStatus ->
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                VerificationRow(
                    label = interfaceStatus.name,
                    value =
                        if (checking && interfaceStatus.status != OnboardingConnectionStatus.CONNECTED) {
                            stringResource(R.string.onboarding_status_waiting)
                        } else {
                            connectionStatusText(interfaceStatus.status)
                        },
                )
                interfaceStatus.endpoint?.let {
                    Text(text = it, style = MaterialTheme.typography.bodySmall)
                }
                if (interfaceStatus.hardwareAttached == true) {
                    Text(
                        text = stringResource(R.string.onboarding_hardware_attached),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (interfaceStatus.peerObserved) {
                    Text(
                        text = stringResource(R.string.onboarding_peer_observed),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
            VerificationRow(
                label = stringResource(R.string.onboarding_peers),
                value =
                    stringResource(
                        if (verification.peerObserved) {
                            R.string.onboarding_peer_observed
                        } else {
                            R.string.onboarding_no_peers_yet
                        },
                    ),
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
            VerificationRow(
                label = stringResource(R.string.onboarding_offline_messages),
                value =
                    if (checking) {
                        stringResource(R.string.onboarding_status_waiting)
                    } else {
                        retrievalStatusText(verification.retrieval)
                    },
                busy = verification.retrieval == OnboardingRetrievalStatus.CHECKING,
            )
            if (showAnnounce && !checking && verification.serviceReady == true) {
                Text(
                    text = stringResource(R.string.onboarding_same_network_guidance),
                    style = MaterialTheme.typography.bodyMedium,
                )
                TextButton(onClick = onAnnounce) {
                    Text(stringResource(R.string.onboarding_announce))
                }
            }
            verification.warning?.let {
                Text(
                    text = it.resolve(context),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun connectionStatusText(status: OnboardingConnectionStatus): String =
    stringResource(
        when (status) {
            OnboardingConnectionStatus.UNKNOWN -> R.string.onboarding_status_unknown
            OnboardingConnectionStatus.WAITING -> R.string.onboarding_status_waiting
            OnboardingConnectionStatus.LISTENING -> R.string.onboarding_status_listening
            OnboardingConnectionStatus.CONNECTED -> R.string.onboarding_status_connected
            OnboardingConnectionStatus.UNAVAILABLE -> R.string.onboarding_status_unavailable
            OnboardingConnectionStatus.ERROR -> R.string.onboarding_status_error
        },
    )

@Composable
private fun retrievalStatusText(status: OnboardingRetrievalStatus): String =
    stringResource(
        when (status) {
            OnboardingRetrievalStatus.UNKNOWN -> R.string.onboarding_offline_unknown
            OnboardingRetrievalStatus.CHECKING -> R.string.onboarding_offline_checking
            OnboardingRetrievalStatus.VERIFIED -> R.string.onboarding_offline_verified
            OnboardingRetrievalStatus.UNAVAILABLE -> R.string.onboarding_offline_unavailable
        },
    )

@Composable
private fun VerificationRow(
    label: String,
    value: String,
    busy: Boolean = false,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (busy) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun SummaryRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    isEnabled: Boolean? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (isEnabled == true) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color =
                    when (isEnabled) {
                        true -> MaterialTheme.colorScheme.primary
                        false -> MaterialTheme.colorScheme.onSurfaceVariant
                        null -> MaterialTheme.colorScheme.onSurface
                    },
            )
        }
    }
}
