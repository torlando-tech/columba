@file:Suppress("TooManyFunctions") // Composable UI file with multiple small components

package network.columba.app.ui.screens.settings.cards

import android.content.Context
import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import network.columba.app.ui.R
import network.columba.app.data.model.EnrichedContact
import network.columba.app.service.SharingSession
import network.columba.app.ui.components.CollapsibleSettingsCard
import network.columba.app.ui.components.ProfileIcon
import network.columba.app.ui.components.ScrollableAlertDialog
import network.columba.app.ui.model.SharingDuration
import network.columba.app.ui.util.rememberLifecycleTickerMillis

/**
 * Settings card for managing location sharing preferences and active sessions.
 *
 * Features:
 * - Master toggle to enable/disable location sharing
 * - List of active sharing sessions with stop buttons
 * - Stop all sharing button
 * - Default duration picker
 * - Location precision picker
 * - Telemetry collector configuration
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LocationSharingCard(
    isExpanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    activeSessions: List<SharingSession>,
    onStopSharing: (String) -> Unit,
    onStopAllSharing: () -> Unit,
    defaultDuration: String,
    onDefaultDurationChange: (String) -> Unit,
    locationPrecisionRadius: Int,
    onLocationPrecisionRadiusChange: (Int) -> Unit,
    // Telemetry collector props
    telemetryCollectorEnabled: Boolean,
    telemetryCollectorAddress: String?,
    telemetrySendIntervalSeconds: Int,
    lastTelemetrySendTime: Long?,
    isSendingTelemetry: Boolean,
    onTelemetryEnabledChange: (Boolean) -> Unit,
    onTelemetryCollectorAddressChange: (String?) -> Unit,
    onTelemetrySendIntervalChange: (Int) -> Unit,
    onTelemetrySendNow: () -> Unit,
    // Telemetry request props
    telemetryRequestEnabled: Boolean,
    telemetryRequestIntervalSeconds: Int,
    lastTelemetryRequestTime: Long?,
    isRequestingTelemetry: Boolean,
    onTelemetryRequestEnabledChange: (Boolean) -> Unit,
    onTelemetryRequestIntervalChange: (Int) -> Unit,
    onRequestTelemetryNow: () -> Unit,
    // Telemetry host mode props (acting as collector for others)
    telemetryHostModeEnabled: Boolean,
    onTelemetryHostModeEnabledChange: (Boolean) -> Unit,
    // Allowed requesters for host mode
    telemetryAllowedRequesters: Set<String>,
    contacts: List<EnrichedContact>,
    onTelemetryAllowedRequestersChange: (Set<String>) -> Unit,
    // Local identity for "Myself" option in host picker
    localDestinationHash: String? = null,
    localDisplayName: String = stringResource(R.string.settings_location_myself),
    localIconName: String? = null,
    localIconForegroundColor: String? = null,
    localIconBackgroundColor: String? = null,
    // Background location permission status
    hasForegroundLocationPermission: Boolean = false,
    hasBackgroundLocationPermission: Boolean = false,
    onBackgroundPermissionClick: () -> Unit = {},
) {
    var showDurationPicker by remember { mutableStateOf(false) }
    var showPrecisionPicker by remember { mutableStateOf(false) }

    CollapsibleSettingsCard(
        title = stringResource(R.string.settings_location_title),
        icon = Icons.Default.LocationOn,
        isExpanded = isExpanded,
        onExpandedChange = onExpandedChange,
        headerAction = {
            Switch(
                checked = enabled,
                onCheckedChange = onEnabledChange,
            )
        },
    ) {
        // Description — communicates master-gate semantics:
        //   ON  = sharing is allowed (you can share from conversations)
        //   OFF = hard kill-switch (active sessions stop, future shares refused)
        // The toggle does NOT auto-flip when you share from a conversation;
        // it's a permission gate, not a status indicator. Active sharing is
        // shown separately in the "Currently sharing with" section below.
        Text(
            text = stringResource(R.string.settings_location_description),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        // Background location permission status indicator
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clickable(
                        onClick = onBackgroundPermissionClick,
                        role = Role.Button,
                    ).padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Default.LocationOn,
                contentDescription = null,
                tint =
                    if (hasBackgroundLocationPermission) {
                        MaterialTheme.colorScheme.primary
                    } else if (hasForegroundLocationPermission) {
                        MaterialTheme.colorScheme.tertiary
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                modifier = Modifier.size(18.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text =
                        if (hasBackgroundLocationPermission) {
                            stringResource(R.string.settings_location_bg_always)
                        } else if (hasForegroundLocationPermission) {
                            stringResource(R.string.settings_location_bg_while_using)
                        } else {
                            stringResource(R.string.settings_location_bg_not_granted)
                        },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text =
                        if (hasBackgroundLocationPermission) {
                            stringResource(R.string.settings_location_bg_tap_change)
                        } else if (hasForegroundLocationPermission) {
                            stringResource(R.string.settings_location_bg_tap_enable)
                        } else {
                            stringResource(R.string.settings_location_bg_tap_grant)
                        },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = stringResource(R.string.settings_location_change_cd),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }

        // Active sessions section (only shown when enabled and there are sessions)
        if (enabled && activeSessions.isNotEmpty()) {
            ActiveSessionsSection(
                sessions = activeSessions,
                onStopSharing = onStopSharing,
                onStopAllSharing = onStopAllSharing,
            )
        }

        HorizontalDivider()

        // Default duration picker
        SettingsRow(
            label = stringResource(R.string.settings_location_default_duration),
            value = getDurationDisplayText(LocalContext.current, defaultDuration),
            onClick = { showDurationPicker = true },
        )

        // Location precision picker
        SettingsRow(
            label = stringResource(R.string.settings_location_precision_label),
            value = getPrecisionRadiusDisplayText(LocalContext.current, locationPrecisionRadius),
            onClick = { showPrecisionPicker = true },
        )

        // Telemetry Collector Section
        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

        TelemetryCollectorSection(
            masterEnabled = enabled,
            enabled = telemetryCollectorEnabled,
            collectorAddress = telemetryCollectorAddress,
            sendIntervalSeconds = telemetrySendIntervalSeconds,
            lastSendTime = lastTelemetrySendTime,
            isSending = isSendingTelemetry,
            onEnabledChange = onTelemetryEnabledChange,
            onCollectorAddressChange = onTelemetryCollectorAddressChange,
            onSendIntervalChange = onTelemetrySendIntervalChange,
            onSendNow = onTelemetrySendNow,
            // Request props
            requestEnabled = telemetryRequestEnabled,
            requestIntervalSeconds = telemetryRequestIntervalSeconds,
            lastRequestTime = lastTelemetryRequestTime,
            isRequesting = isRequestingTelemetry,
            onRequestEnabledChange = onTelemetryRequestEnabledChange,
            onRequestIntervalChange = onTelemetryRequestIntervalChange,
            onRequestNow = onRequestTelemetryNow,
            // Host mode props
            hostModeEnabled = telemetryHostModeEnabled,
            onHostModeEnabledChange = onTelemetryHostModeEnabledChange,
            // Allowed requesters props
            allowedRequesters = telemetryAllowedRequesters,
            contacts = contacts,
            onAllowedRequestersChange = onTelemetryAllowedRequestersChange,
            // Local identity for "Myself" option
            localDestinationHash = localDestinationHash,
            localDisplayName = localDisplayName,
            localIconName = localIconName,
            localIconForegroundColor = localIconForegroundColor,
            localIconBackgroundColor = localIconBackgroundColor,
        )
    }

    // Duration picker dialog
    if (showDurationPicker) {
        DurationPickerDialog(
            currentDuration = defaultDuration,
            onDurationSelected = {
                onDefaultDurationChange(it)
                showDurationPicker = false
            },
            onDismiss = { showDurationPicker = false },
        )
    }

    // Precision picker dialog
    if (showPrecisionPicker) {
        PrecisionRadiusPickerDialog(
            currentRadius = locationPrecisionRadius,
            onRadiusSelected = {
                onLocationPrecisionRadiusChange(it)
                showPrecisionPicker = false
            },
            onDismiss = { showPrecisionPicker = false },
        )
    }
}

@Composable
private fun ActiveSessionsSection(
    sessions: List<SharingSession>,
    onStopSharing: (String) -> Unit,
    onStopAllSharing: () -> Unit,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(R.string.settings_location_currently_sharing),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        sessions.forEach { session ->
            ActiveSessionRow(
                session = session,
                onStopSharing = { onStopSharing(session.destinationHash) },
            )
        }

        if (sessions.size > 1) {
            Spacer(modifier = Modifier.height(4.dp))
            OutlinedButton(
                onClick = onStopAllSharing,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.settings_location_stop_all))
            }
        }
    }
}

@Composable
private fun ActiveSessionRow(
    session: SharingSession,
    onStopSharing: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(start = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(
            modifier = Modifier.weight(1f),
        ) {
            Text(
                text = session.displayName,
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = formatTimeRemaining(LocalContext.current, session.endTime),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TextButton(onClick = onStopSharing) {
            Text(stringResource(R.string.settings_location_stop))
        }
    }
}

@Composable
private fun SettingsRow(
    label: String,
    value: String,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Icon(
            imageVector = Icons.Default.ChevronRight,
            contentDescription = stringResource(R.string.settings_location_select_cd),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(24.dp),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DurationPickerDialog(
    currentDuration: String,
    onDurationSelected: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    ScrollableAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_location_duration_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.settings_location_duration_prompt),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SharingDuration.entries.forEach { duration ->
                        FilterChip(
                            selected = currentDuration == duration.name,
                            onClick = { onDurationSelected(duration.name) },
                            label = { Text(duration.displayText) },
                            colors =
                                FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                ),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.settings_location_done))
            }
        },
    )
}

/**
 * Precision radius presets for the picker.
 */
private enum class PrecisionPreset(
    val radiusMeters: Int,
    @StringRes val displayNameRes: Int,
    @StringRes val descriptionRes: Int,
) {
    PRECISE(0, R.string.settings_location_precision_precise, R.string.settings_location_precision_precise_desc),
    NEIGHBORHOOD(1000, R.string.settings_location_precision_neighborhood, R.string.settings_location_precision_neighborhood_desc),
    CITY(10000, R.string.settings_location_precision_city, R.string.settings_location_precision_city_desc),
    REGION(100000, R.string.settings_location_precision_region, R.string.settings_location_precision_region_desc),
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PrecisionRadiusPickerDialog(
    currentRadius: Int,
    onRadiusSelected: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    ScrollableAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_location_precision_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    stringResource(R.string.settings_location_precision_prompt),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(modifier = Modifier.height(8.dp))

                PrecisionPreset.entries.forEach { preset ->
                    PrecisionRadiusOption(
                        title = stringResource(preset.displayNameRes),
                        description = stringResource(preset.descriptionRes),
                        isSelected = currentRadius == preset.radiusMeters,
                        onClick = { onRadiusSelected(preset.radiusMeters) },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.settings_location_done))
            }
        },
    )
}

@Composable
private fun PrecisionRadiusOption(
    title: String,
    description: String,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    FilterChip(
        selected = isSelected,
        onClick = onClick,
        label = {
            Column(modifier = Modifier.padding(vertical = 4.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                )
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        modifier = Modifier.fillMaxWidth(),
        colors =
            FilterChipDefaults.filterChipColors(
                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ),
    )
}

/**
 * Format time remaining until sharing session ends.
 */
internal fun formatTimeRemaining(context: Context, endTime: Long?): String {
    if (endTime == null) return context.getString(R.string.settings_location_until_stopped)
    val remaining = endTime - System.currentTimeMillis()
    if (remaining <= 0) return context.getString(R.string.settings_location_expiring)

    val minutes = remaining / 60_000
    val hours = minutes / 60

    return when {
        hours > 0 -> context.getString(R.string.settings_location_remaining_hm, hours, minutes % 60)
        else -> context.getString(R.string.settings_location_remaining_m, minutes)
    }
}

/**
 * Get display text for a SharingDuration enum name.
 */
internal fun getDurationDisplayText(context: Context, durationName: String): String =
    try {
        SharingDuration.valueOf(durationName).displayText
    } catch (@Suppress("SwallowedException") e: IllegalArgumentException) {
        context.getString(R.string.settings_location_duration_fallback)
    }

/**
 * Get display text for a precision radius setting.
 */
internal fun getPrecisionRadiusDisplayText(context: Context, radiusMeters: Int): String =
    when (radiusMeters) {
        0 -> context.getString(R.string.settings_location_precise)
        1000 -> context.getString(R.string.settings_location_precise_neighborhood)
        10000 -> context.getString(R.string.settings_location_precise_city)
        100000 -> context.getString(R.string.settings_location_precise_region)
        else -> if (radiusMeters >= 1000) "${radiusMeters / 1000}km" else "${radiusMeters}m"
    }

// =============================================================================
// Telemetry Collector Section
// =============================================================================

/**
 * Section for configuring telemetry collector integration.
 * Allows users to send location to a collector and receive locations from multiple peers.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TelemetryCollectorSection(
    masterEnabled: Boolean,
    enabled: Boolean,
    collectorAddress: String?,
    sendIntervalSeconds: Int,
    lastSendTime: Long?,
    isSending: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    onCollectorAddressChange: (String?) -> Unit,
    onSendIntervalChange: (Int) -> Unit,
    onSendNow: () -> Unit,
    // Request props
    requestEnabled: Boolean,
    requestIntervalSeconds: Int,
    lastRequestTime: Long?,
    isRequesting: Boolean,
    onRequestEnabledChange: (Boolean) -> Unit,
    onRequestIntervalChange: (Int) -> Unit,
    onRequestNow: () -> Unit,
    // Host mode props (acting as collector for others)
    hostModeEnabled: Boolean,
    onHostModeEnabledChange: (Boolean) -> Unit,
    // Allowed requesters for host mode
    allowedRequesters: Set<String>,
    contacts: List<EnrichedContact>,
    onAllowedRequestersChange: (Set<String>) -> Unit,
    // Local identity for "Myself" option in host picker
    localDestinationHash: String? = null,
    localDisplayName: String = stringResource(R.string.settings_location_myself),
    localIconName: String? = null,
    localIconForegroundColor: String? = null,
    localIconBackgroundColor: String? = null,
) {
    var showAllowedRequestersDialog by remember { mutableStateOf(false) }
    var showContactPicker by remember { mutableStateOf(false) }

    // Check if "Myself" is selected as host
    val isSelfSelected =
        localDestinationHash != null &&
            collectorAddress.equals(localDestinationHash, ignoreCase = true)

    // Find the selected contact for display (null if "Myself" is selected)
    val selectedContact =
        if (isSelfSelected) {
            null
        } else {
            contacts.find {
                it.destinationHash.equals(collectorAddress, ignoreCase = true)
            }
        }

    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Header
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Default.CloudUpload,
                contentDescription = stringResource(R.string.settings_location_group_tracker),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = stringResource(R.string.settings_location_group_tracker),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
            )
        }

        // Description
        Text(
            text = stringResource(R.string.settings_location_group_description),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        // Enable toggle. Disabled when the master location-sharing toggle
        // (top of this card) is off — `LocationSharingManager` +
        // `TelemetryCollectorManager` both gate outbound location data
        // through that flag, so the share toggle here is non-functional
        // and silently refuses. Disabling here keeps the user from tapping
        // a toggle that "doesn't react" and surfaces a hint pointing them
        // back to the master.
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clickable(
                        interactionSource = null,
                        indication = null,
                        enabled = masterEnabled,
                    ) { onEnabledChange(!enabled) },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.settings_location_share_with_group),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color =
                        if (masterEnabled) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                )
                Text(
                    text =
                        if (masterEnabled) {
                            stringResource(R.string.settings_location_share_auto)
                        } else {
                            stringResource(R.string.settings_location_share_enable_master)
                        },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = enabled && masterEnabled,
                onCheckedChange = null,
                enabled = masterEnabled,
            )
        }

        // Select from contacts
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = stringResource(R.string.settings_location_group_host),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clickable { showContactPicker = true }
                        .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (isSelfSelected) {
                    val hashBytes =
                        localDestinationHash
                            ?.chunked(2)
                            ?.mapNotNull { it.toIntOrNull(16)?.toByte() }
                            ?.toByteArray() ?: ByteArray(0)
                    ProfileIcon(
                        iconName = localIconName,
                        foregroundColor = localIconForegroundColor,
                        backgroundColor = localIconBackgroundColor,
                        size = 24.dp,
                        fallbackHash = hashBytes,
                    )
                } else if (selectedContact != null) {
                    val hashBytes =
                        selectedContact.destinationHash
                            .chunked(2)
                            .mapNotNull { it.toIntOrNull(16)?.toByte() }
                            .toByteArray()
                    ProfileIcon(
                        iconName = selectedContact.iconName,
                        foregroundColor = selectedContact.iconForegroundColor,
                        backgroundColor = selectedContact.iconBackgroundColor,
                        size = 24.dp,
                        fallbackHash = hashBytes,
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.Person,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
                Text(
                    text =
                        when {
                            isSelfSelected -> stringResource(R.string.settings_location_self, localDisplayName)
                            selectedContact != null -> selectedContact.displayName
                            collectorAddress != null -> collectorAddress
                            else -> stringResource(R.string.settings_location_select_from_contacts)
                        },
                    style = MaterialTheme.typography.bodyMedium,
                    color =
                        if (isSelfSelected || selectedContact != null || collectorAddress != null) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // Contact picker dialog
        if (showContactPicker) {
            GroupHostPickerDialog(
                contacts = contacts,
                selectedHash = collectorAddress,
                onContactSelected = { contact ->
                    onCollectorAddressChange(contact.destinationHash.lowercase())
                    showContactPicker = false
                },
                onUnset = {
                    onCollectorAddressChange(null)
                    showContactPicker = false
                },
                onDismiss = { showContactPicker = false },
                localDestinationHash = localDestinationHash,
                localDisplayName = localDisplayName,
                localIconName = localIconName,
                localIconForegroundColor = localIconForegroundColor,
                localIconBackgroundColor = localIconBackgroundColor,
                onSelfSelected = {
                    if (localDestinationHash != null) {
                        onCollectorAddressChange(localDestinationHash.lowercase())
                        showContactPicker = false
                    }
                },
            )
        }

        // Send interval chips
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = stringResource(R.string.settings_location_send_every, formatTelemetryIntervalDisplay(sendIntervalSeconds)),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.primary,
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TelemetryIntervalChip(
                    label = stringResource(R.string.settings_location_interval_5min),
                    selected = sendIntervalSeconds == 300,
                    enabled = enabled && collectorAddress != null,
                    onClick = { onSendIntervalChange(300) },
                )
                TelemetryIntervalChip(
                    label = stringResource(R.string.settings_location_interval_15min),
                    selected = sendIntervalSeconds == 900,
                    enabled = enabled && collectorAddress != null,
                    onClick = { onSendIntervalChange(900) },
                )
                TelemetryIntervalChip(
                    label = stringResource(R.string.settings_location_interval_30min),
                    selected = sendIntervalSeconds == 1800,
                    enabled = enabled && collectorAddress != null,
                    onClick = { onSendIntervalChange(1800) },
                )
                TelemetryIntervalChip(
                    label = "1hr",
                    selected = sendIntervalSeconds == 3600,
                    enabled = enabled && collectorAddress != null,
                    onClick = { onSendIntervalChange(3600) },
                )
            }
        }

        // Send Now button with last send time
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Button(
                onClick = onSendNow,
                enabled = enabled && !isSending && collectorAddress != null,
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.secondary,
                    ),
            ) {
                if (isSending) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onSecondary,
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.settings_location_sending))
                } else {
                    Icon(
                        imageVector = Icons.Default.Send,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.settings_location_send_now))
                }
            }
            // Last send timestamp with periodic refresh
            if (lastSendTime != null) {
                val currentTime = rememberLifecycleTickerMillis(periodMs = 5_000L)
                Text(
                    text = stringResource(R.string.settings_location_last_sent, formatTelemetryRelativeTime(lastSendTime, currentTime)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // Divider between send and receive sections
        HorizontalDivider(
            modifier = Modifier.padding(vertical = 4.dp),
            color = MaterialTheme.colorScheme.outlineVariant,
        )

        // Request toggle (receive from collector)
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clickable(
                        interactionSource = null,
                        indication = null,
                        enabled = collectorAddress != null,
                    ) { onRequestEnabledChange(!requestEnabled) },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.settings_location_receive_from_group),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color =
                        if (collectorAddress != null) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                )
                Text(
                    text = stringResource(R.string.settings_location_get_periodically),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = requestEnabled,
                onCheckedChange = null,
                enabled = collectorAddress != null,
            )
        }

        // Request interval chips
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = stringResource(R.string.settings_location_request_every, formatTelemetryIntervalDisplay(requestIntervalSeconds)),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color =
                    if (requestEnabled && collectorAddress != null) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TelemetryIntervalChip(
                    label = stringResource(R.string.settings_location_interval_5min),
                    selected = requestIntervalSeconds == 300,
                    enabled = requestEnabled && collectorAddress != null,
                    onClick = { onRequestIntervalChange(300) },
                )
                TelemetryIntervalChip(
                    label = stringResource(R.string.settings_location_interval_15min),
                    selected = requestIntervalSeconds == 900,
                    enabled = requestEnabled && collectorAddress != null,
                    onClick = { onRequestIntervalChange(900) },
                )
                TelemetryIntervalChip(
                    label = stringResource(R.string.settings_location_interval_30min),
                    selected = requestIntervalSeconds == 1800,
                    enabled = requestEnabled && collectorAddress != null,
                    onClick = { onRequestIntervalChange(1800) },
                )
                TelemetryIntervalChip(
                    label = "1hr",
                    selected = requestIntervalSeconds == 3600,
                    enabled = requestEnabled && collectorAddress != null,
                    onClick = { onRequestIntervalChange(3600) },
                )
            }
        }

        // Request Now button with last request time
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedButton(
                onClick = {
                    android.util.Log.d("LocationSharingCard", "Request Now clicked! collectorAddress=$collectorAddress, isRequesting=$isRequesting")
                    onRequestNow()
                },
                enabled = !isRequesting && collectorAddress != null,
            ) {
                if (isRequesting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.settings_location_requesting))
                } else {
                    Icon(
                        imageVector = Icons.Default.CloudDownload,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.settings_location_request_now))
                }
            }
            // Last request timestamp with periodic refresh
            if (lastRequestTime != null) {
                val currentTime = rememberLifecycleTickerMillis(periodMs = 5_000L)
                Text(
                    text = stringResource(R.string.settings_location_last_received, formatTelemetryRelativeTime(lastRequestTime, currentTime)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // Divider between receive and host sections
        HorizontalDivider(
            modifier = Modifier.padding(vertical = 4.dp),
            color = MaterialTheme.colorScheme.outlineVariant,
        )

        // Host mode toggle (act as collector for others)
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clickable(
                        interactionSource = null,
                        indication = null,
                    ) { onHostModeEnabledChange(!hostModeEnabled) },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.settings_location_host_group),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = stringResource(R.string.settings_location_host_group_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = hostModeEnabled,
                onCheckedChange = null,
            )
        }

        // Allowed requesters section (only visible when host mode is enabled)
        if (hostModeEnabled) {
            Spacer(modifier = Modifier.height(8.dp))

            AllowedRequestersSection(
                allowedRequesters = allowedRequesters,
                contacts = contacts,
                onEditClick = { showAllowedRequestersDialog = true },
            )
        }
    }

    // Allowed requesters dialog
    if (showAllowedRequestersDialog) {
        AllowedRequestersDialog(
            contacts = contacts,
            allowedRequesters = allowedRequesters,
            onDismiss = { showAllowedRequestersDialog = false },
            onConfirm = { selectedHashes ->
                onAllowedRequestersChange(selectedHashes)
                showAllowedRequestersDialog = false
            },
        )
    }
}

@Composable
private fun AllowedRequestersSection(
    allowedRequesters: Set<String>,
    contacts: List<EnrichedContact>,
    onEditClick: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        // Header row with Edit button
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(R.string.settings_location_allowed_requesters),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
            IconButton(onClick = onEditClick) {
                Icon(
                    imageVector = Icons.Default.Edit,
                    contentDescription = stringResource(R.string.settings_location_edit_allowed_cd),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        // Warning when no contacts are selected (blocks all)
        if (allowedRequesters.isEmpty()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = stringResource(R.string.settings_location_no_contacts_blocked),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        } else {
            // Show count and list of selected contacts
            val selectedContacts = contacts.filter { it.destinationHash in allowedRequesters }
            val displayNames = selectedContacts.map { it.displayName }.take(3)
            val remaining = selectedContacts.size - displayNames.size

            val displayText =
                if (remaining > 0) {
                    displayNames.joinToString(", ") + stringResource(R.string.settings_location_more, remaining)
                } else {
                    displayNames.joinToString(", ")
                }

            Text(
                text = displayText.ifEmpty { stringResource(R.string.settings_location_n_selected, allowedRequesters.size) },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = stringResource(R.string.settings_location_only_selected_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            )
        }
    }
}

@Composable
private fun AllowedRequestersDialog(
    contacts: List<EnrichedContact>,
    allowedRequesters: Set<String>,
    onDismiss: () -> Unit,
    onConfirm: (Set<String>) -> Unit,
) {
    var selectedHashes by remember { mutableStateOf(allowedRequesters) }
    var searchQuery by remember { mutableStateOf("") }

    // Filter contacts by search query, deduplicate to prevent LazyColumn key crash (#542)
    val filteredContacts =
        remember(contacts, searchQuery) {
            val base =
                if (searchQuery.isBlank()) {
                    contacts
                } else {
                    contacts.filter { contact ->
                        contact.displayName.contains(searchQuery, ignoreCase = true) ||
                            contact.destinationHash.contains(searchQuery, ignoreCase = true)
                    }
                }
            base.distinctBy { it.destinationHash }
        }

    ScrollableAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_location_select_allowed_title)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Description
                Text(
                    text = stringResource(R.string.settings_location_select_allowed_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                // Search field
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    label = { Text(stringResource(R.string.settings_location_search_contacts)) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )

                // Contact list
                LazyColumn(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = 300.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(filteredContacts, key = { it.destinationHash }) { contact ->
                        ContactSelectionRow(
                            contact = contact,
                            isSelected = contact.destinationHash in selectedHashes,
                            onSelectionChange = { selected ->
                                selectedHashes =
                                    if (selected) {
                                        selectedHashes + contact.destinationHash
                                    } else {
                                        selectedHashes - contact.destinationHash
                                    }
                            },
                        )
                    }
                }

                // Show count
                if (selectedHashes.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.settings_location_contacts_selected, selectedHashes.size),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(selectedHashes) }) {
                Text(stringResource(R.string.settings_location_done))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.settings_location_cancel))
            }
        },
    )
}

@Composable
private fun ContactSelectionRow(
    contact: EnrichedContact,
    isSelected: Boolean,
    onSelectionChange: (Boolean) -> Unit,
) {
    val hashBytes =
        contact.destinationHash
            .chunked(2)
            .mapNotNull { it.toIntOrNull(16)?.toByte() }
            .toByteArray()

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable { onSelectionChange(!isSelected) }
                .padding(horizontal = 8.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ProfileIcon(
            iconName = contact.iconName,
            foregroundColor = contact.iconForegroundColor,
            backgroundColor = contact.iconBackgroundColor,
            size = 40.dp,
            fallbackHash = hashBytes,
        )

        Spacer(modifier = Modifier.width(12.dp))

        Text(
            text = contact.displayName,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
        )

        Checkbox(
            checked = isSelected,
            onCheckedChange = onSelectionChange,
        )
    }
}

@Composable
private fun TelemetryIntervalChip(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        enabled = enabled,
        label = { Text(label) },
    )
}

/**
 * Format a timestamp as relative time (e.g., "2 minutes ago", "Just now").
 */
@Composable
private fun formatTelemetryRelativeTime(
    timestamp: Long,
    now: Long = System.currentTimeMillis(),
): String {
    val diff = now - timestamp

    return when {
        diff < 5_000 -> stringResource(R.string.settings_location_just_now)
        diff < 60_000 -> {
            val seconds = (diff / 1000).toInt()
            pluralStringResource(R.plurals.settings_location_seconds_ago, seconds, seconds)
        }
        diff < 3_600_000 -> {
            val minutes = (diff / 60_000).toInt()
            pluralStringResource(R.plurals.settings_location_minutes_ago, minutes, minutes)
        }
        diff < 86_400_000 -> {
            val hours = (diff / 3_600_000).toInt()
            pluralStringResource(R.plurals.settings_location_hours_ago, hours, hours)
        }
        else -> {
            val days = (diff / 86_400_000).toInt()
            pluralStringResource(R.plurals.settings_location_days_ago, days, days)
        }
    }
}

/**
 * Format interval in seconds to a readable string.
 */
private fun formatTelemetryIntervalDisplay(seconds: Int): String {
    val hours = seconds / 3600
    val minutes = (seconds % 3600) / 60
    val secs = seconds % 60

    return when {
        seconds < 60 -> "${seconds}s"
        hours > 0 && minutes == 0 && secs == 0 -> "${hours}hr"
        hours > 0 -> "${hours}h ${minutes}m"
        secs == 0 -> "${minutes}min"
        else -> "${minutes}m ${secs}s"
    }
}

/**
 * Dialog for selecting a contact as the group host/collector.
 */
@Composable
@Suppress("LongParameterList") // UI composable with display props
private fun GroupHostPickerDialog(
    contacts: List<EnrichedContact>,
    selectedHash: String?,
    onContactSelected: (EnrichedContact) -> Unit,
    onUnset: () -> Unit,
    onDismiss: () -> Unit,
    localDestinationHash: String? = null,
    localDisplayName: String = stringResource(R.string.settings_location_myself),
    localIconName: String? = null,
    localIconForegroundColor: String? = null,
    localIconBackgroundColor: String? = null,
    onSelfSelected: () -> Unit = {},
) {
    val isSelfSelected =
        localDestinationHash != null &&
            selectedHash.equals(localDestinationHash, ignoreCase = true)

    ScrollableAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_location_select_group_host_title)) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Caution text
                Text(
                    text = stringResource(R.string.settings_location_select_group_host_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                if (contacts.isEmpty() && localDestinationHash == null) {
                    Text(
                        text = stringResource(R.string.settings_location_no_contacts_available),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 350.dp),
                    ) {
                        // "Myself" option at the top
                        if (localDestinationHash != null) {
                            item {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .clickable(onClick = onSelfSelected)
                                            .padding(horizontal = 8.dp, vertical = 12.dp),
                                ) {
                                    val hashBytes =
                                        localDestinationHash
                                            .chunked(2)
                                            .mapNotNull { it.toIntOrNull(16)?.toByte() }
                                            .toByteArray()
                                    ProfileIcon(
                                        iconName = localIconName,
                                        foregroundColor = localIconForegroundColor,
                                        backgroundColor = localIconBackgroundColor,
                                        size = 40.dp,
                                        fallbackHash = hashBytes,
                                    )
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Text(
                                        text = stringResource(R.string.settings_location_self, localDisplayName),
                                        style = MaterialTheme.typography.bodyLarge,
                                        color =
                                            if (isSelfSelected) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurface
                                            },
                                        fontWeight = if (isSelfSelected) FontWeight.Bold else FontWeight.Normal,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                HorizontalDivider()
                            }
                        }
                        // "None" option to unset the group host
                        if (selectedHash != null) {
                            item {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .clickable(onClick = onUnset)
                                            .padding(horizontal = 8.dp, vertical = 12.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Person,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(40.dp),
                                    )
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Text(
                                        text = stringResource(R.string.settings_location_none),
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                HorizontalDivider()
                            }
                        }
                        items(contacts.sortedBy { it.displayName.lowercase() }) { contact ->
                            GroupHostContactRow(
                                contact = contact,
                                isSelected = contact.destinationHash.equals(selectedHash, ignoreCase = true),
                                onClick = { onContactSelected(contact) },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.settings_location_cancel))
            }
        },
    )
}

/**
 * A clickable row displaying a contact for single selection.
 */
@Composable
private fun GroupHostContactRow(
    contact: EnrichedContact,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 8.dp, vertical = 12.dp),
    ) {
        val hashBytes =
            contact.destinationHash
                .chunked(2)
                .mapNotNull { it.toIntOrNull(16)?.toByte() }
                .toByteArray()

        ProfileIcon(
            iconName = contact.iconName,
            foregroundColor = contact.iconForegroundColor,
            backgroundColor = contact.iconBackgroundColor,
            size = 40.dp,
            fallbackHash = hashBytes,
        )

        Spacer(modifier = Modifier.width(12.dp))

        Text(
            text = contact.displayName,
            style = MaterialTheme.typography.bodyLarge,
            color =
                if (isSelected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
            modifier = Modifier.weight(1f),
        )
    }
}
