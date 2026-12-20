package network.columba.app.ui.screens.tcpclient

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import network.columba.app.ui.components.IfacConfigCard
import network.columba.app.ui.R
import network.columba.app.ui.components.InterfaceModeSelector
import network.columba.app.ui.components.NetworkRestrictionSelector
import network.columba.app.util.validation.InputValidator
import network.columba.app.util.validation.ValidationResult
import network.columba.app.util.validation.messageResource
import network.columba.app.viewmodel.TcpClientWizardState

/** How long to follow the fixed-MTU card's expansion before settling the scroll. */
private const val FIXED_MTU_REVEAL_TIMEOUT_MS = 600L

/**
 * Step 2: Review and Configure
 *
 * Shows the selected server information and allows editing
 * interface name, host, and port.
 */
@Composable
fun ReviewConfigureStep(
    state: TcpClientWizardState,
    onInterfaceNameChange: (String) -> Unit,
    onTargetHostChange: (String) -> Unit,
    onTargetPortChange: (String) -> Unit,
    onNetworkNameChange: (String) -> Unit,
    onPassphraseChange: (String) -> Unit,
    onPassphraseVisibilityToggle: () -> Unit,
    onNetworkRestrictionChange: (String) -> Unit,
    onInterfaceModeChange: (String) -> Unit,
    onBootstrapOnlyToggle: (Boolean) -> Unit,
    onSocksProxyToggle: (Boolean) -> Unit,
    onSocksProxyHostChange: (String) -> Unit,
    onSocksProxyPortChange: (String) -> Unit,
    onKissFramingToggle: (Boolean) -> Unit,
    onFixedMtuChange: (String) -> Unit,
) {
    val scrollState = rememberScrollState()
    val scope = rememberCoroutineScope()

    // Enabling KISS framing expands the fixed-MTU field at the bottom of the
    // form; follow the expansion and settle at the bottom so the new field is
    // not left hidden below the fold.
    val revealFixedMtuField: () -> Unit = {
        scope.launch {
            withTimeoutOrNull(FIXED_MTU_REVEAL_TIMEOUT_MS) {
                snapshotFlow { scrollState.maxValue }
                    .drop(1)
                    .collect { scrollState.animateScrollTo(it) }
            }
            scrollState.animateScrollTo(scrollState.maxValue)
        }
    }

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .padding(16.dp)
                .verticalScroll(scrollState),
    ) {
        // Server summary card
        Card(
            colors =
                CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                ),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Default.Cloud,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(
                        stringResource(R.string.tcp_wizard_server),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f),
                    )
                    Text(
                        if (state.isCustomMode) stringResource(R.string.tcp_wizard_custom_server) else state.selectedServer?.name.orEmpty(),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }
        }

        Spacer(Modifier.height(24.dp))

        // Interface name
        OutlinedTextField(
            value = state.interfaceName,
            onValueChange = onInterfaceNameChange,
            label = { Text(stringResource(R.string.tcp_wizard_interface_name)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )

        Spacer(Modifier.height(16.dp))

        // Target host
        OutlinedTextField(
            value = state.targetHost,
            onValueChange = onTargetHostChange,
            label = { Text(stringResource(R.string.tcp_wizard_target_host)) },
            placeholder = { Text(stringResource(R.string.tcp_wizard_target_host_placeholder)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )

        Spacer(Modifier.height(16.dp))

        // Target port
        OutlinedTextField(
            value = state.targetPort,
            onValueChange = onTargetPortChange,
            label = { Text(stringResource(R.string.tcp_wizard_target_port)) },
            placeholder = { Text("4242") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )

        Spacer(Modifier.height(24.dp))

        // IFAC (network_name + passphrase). Auto-filled when reached from a
        // discovered interface that published IFAC; otherwise optional user input.
        IfacConfigCard(
            networkName = state.networkName,
            passphrase = state.passphrase,
            passphraseVisible = state.passphraseVisible,
            onNetworkNameChange = onNetworkNameChange,
            onPassphraseChange = onPassphraseChange,
            onPassphraseVisibilityToggle = onPassphraseVisibilityToggle,
        )

        Spacer(Modifier.height(16.dp))

        // Network transport restriction (Wi-Fi / Cellular / Any).
        Card(
            colors =
                CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                ),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                NetworkRestrictionSelector(
                    selectedRestriction = state.networkRestriction,
                    onRestrictionChange = onNetworkRestrictionChange,
                )
            }
        }

        Spacer(Modifier.height(16.dp))

        // Interface mode (RNS config "mode" key); one of InterfaceMode.value.
        Card(
            colors =
                CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                ),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                InterfaceModeSelector(
                    selectedMode = state.interfaceMode,
                    onModeChange = onInterfaceModeChange,
                )
            }
        }

        Spacer(Modifier.height(16.dp))

        // Bootstrap interface toggle (RNS 1.1.x feature)
        Card(
            colors =
                CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                ),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.tcp_wizard_bootstrap),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        stringResource(R.string.tcp_wizard_bootstrap_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(16.dp))
                Switch(
                    checked = state.bootstrapOnly,
                    onCheckedChange = onBootstrapOnlyToggle,
                )
            }
        }

        Spacer(Modifier.height(16.dp))

        // Tor/Orbot SOCKS proxy toggle
        Card(
            colors =
                CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                ),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column {
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.tcp_wizard_tor),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            stringResource(R.string.tcp_wizard_tor_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(16.dp))
                    Switch(
                        checked = state.socksProxyEnabled,
                        onCheckedChange = onSocksProxyToggle,
                    )
                }

                // Show proxy host/port fields when enabled
                AnimatedVisibility(visible = state.socksProxyEnabled) {
                    Column(
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    ) {
                        OutlinedTextField(
                            value = state.socksProxyHost,
                            onValueChange = onSocksProxyHostChange,
                            label = { Text(stringResource(R.string.tcp_wizard_socks_host)) },
                            placeholder = { Text("127.0.0.1") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = state.socksProxyPort,
                            onValueChange = onSocksProxyPortChange,
                            label = { Text(stringResource(R.string.tcp_wizard_socks_port)) },
                            placeholder = { Text("9050") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        // KISS-over-TCP framing toggle (software TNC / soundmodem endpoints)
        Card(
            colors =
                CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                ),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .toggleable(
                                value = state.kissFraming,
                                role = Role.Switch,
                                // Revealing the expanded fixed-MTU field here
                                // (not in a state effect) keeps the scroll tied
                                // to the user's toggle, not to screen loads.
                                onValueChange = { enabled ->
                                    onKissFramingToggle(enabled)
                                    if (enabled) revealFixedMtuField()
                                },
                            ).padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.tcp_wizard_kiss_framing_title),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            stringResource(R.string.tcp_wizard_kiss_framing_description),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(16.dp))
                    // The row handles the toggle; the switch only reflects state.
                    Switch(checked = state.kissFraming, onCheckedChange = null)
                }

                // RNS fixed_mtu: only meaningful for KISS modem links that
                // impose a specific frame size.
                AnimatedVisibility(visible = state.kissFraming) {
                    // Blank means automatic MTU, so only a typed value can be invalid.
                    val mtuError =
                        (InputValidator.validateMtu(state.fixedMtu) as? ValidationResult.Error)
                            .takeIf { state.fixedMtu.isNotBlank() }

                    @Suppress("SpreadOperator") // stringResource's vararg signature is the platform API shape
                    val mtuMessage =
                        mtuError?.let {
                            stringResource(it.reason.messageResource(), *it.args.toTypedArray())
                        } ?: stringResource(R.string.tcp_wizard_fixed_mtu_hint)
                    Column(
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    ) {
                        OutlinedTextField(
                            value = state.fixedMtu,
                            onValueChange = onFixedMtuChange,
                            label = { Text(stringResource(R.string.tcp_wizard_fixed_mtu)) },
                            placeholder = { Text("500") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            isError = mtuError != null,
                            supportingText = {
                                Text(mtuMessage, style = MaterialTheme.typography.bodySmall)
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        )
                    }
                }
            }
        }
    }
}
