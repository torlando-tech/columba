package network.columba.app.test

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.unit.dp
import network.columba.app.ui.screens.onboarding.OnboardingInterfaceType
import network.columba.app.ui.screens.onboarding.OnboardingPagerScreen

/**
 * State the [OnboardingPagerScreen] harness renders with.
 *
 * The screen takes state + callbacks only (its ViewModels stay in :app and are
 * wired at the navigation call site), so a harness test renders it with the
 * state it wants to characterize instead of a live object graph. The defaults
 * mirror `OnboardingState`'s defaults — the states the screen's own tests
 * (`OnboardingPagerScreenTest`) already use. Everything the screen reads is
 * explicit.
 */
data class OnboardingScreenTestFixtures(
    val crashReportingAvailable: Boolean,
    val currentPage: Int = 0,
    val displayName: String = "",
    val selectedInterfaces: Set<OnboardingInterfaceType> = setOf(OnboardingInterfaceType.AUTO),
    val isSaving: Boolean = false,
    val isLoading: Boolean = false,
    val blePermissionsGranted: Boolean = false,
    val blePermissionsDenied: Boolean = false,
    val notificationsGranted: Boolean = false,
    val batteryOptimizationExempt: Boolean = false,
    val crashReportingEnabled: Boolean = false,
    val identityHash: String? = "test_identity_hash",
    val destinationHash: String? = "test_destination_hash",
    val qrCodeData: String? = "test_qr_data",
    /**
     * Deterministic recomposition trigger the rendered composition reads; see
     * [RecompositionChurn]. Call [churn] between interactions (the default) or
     * suppress with `churn.withoutChurn { }`. A test class that renders several
     * fixtures through one harness (the `bothVariants` key()-swap pattern) shares
     * one instance across them so the tick is counted per composed variant.
     */
    val churn: RecompositionChurn = RecompositionChurn(),
) {

    /**
     * Forces one recomposition of the rendered screen and waits for it to
     * settle: the churn contract — recomposition must be observationally
     * silent except for changes the state itself requires. No-op inside
     * `churn.withoutChurn { }`.
     */
    fun churn(rule: ComposeTestRule) = rule.churn(churn)

    /**
     * Render the screen with this fixture's state. The callbacks the tests
     * record against are parameters; everything else gets the neutral value
     * the screen's own tests use.
     */
    @Composable
    fun Render(
        onSkip: () -> Unit = {},
        onCheckInitialBatteryState: () -> Unit = {},
        onRefreshPermissionState: () -> Unit = {},
        onCurrentPageChange: (Int) -> Unit = {},
        onDisplayNameChange: (String) -> Unit = {},
        onInterfaceToggle: (OnboardingInterfaceType) -> Unit = {},
        onRequestBlePermissions: () -> Unit = {},
        onNotificationPermissionResult: (Boolean) -> Unit = {},
        onEnableBatteryOptimization: () -> Unit = {},
        onCrashReportingToggle: (Boolean) -> Unit = {},
        onStartMessaging: (hasLoRaSelected: Boolean) -> Unit = {},
        onOnboardingComplete: (navigateToRNodeWizard: Boolean) -> Unit = {},
        onImportData: () -> Unit = {},
    ) {
        // Read so a churn bump recomposes the whole Render body — the shape of
        // the ordinary state change a real caller's recomposition produces.
        @Suppress("UNUSED_EXPRESSION")
        churn.tick
        OnboardingPagerScreen(
            onOnboardingComplete = onOnboardingComplete,
            onImportData = onImportData,
            crashReportingAvailable = crashReportingAvailable,
            currentPage = currentPage,
            isLoading = isLoading,
            isSaving = isSaving,
            displayName = displayName,
            selectedInterfaces = selectedInterfaces,
            blePermissionsGranted = blePermissionsGranted,
            blePermissionsDenied = blePermissionsDenied,
            notificationsGranted = notificationsGranted,
            batteryOptimizationExempt = batteryOptimizationExempt,
            crashReportingEnabled = crashReportingEnabled,
            identityHash = identityHash,
            destinationHash = destinationHash,
            qrCodeData = qrCodeData,
            identityQrDialog = { _ -> },
            notificationPrivacyChooser = { TestNotificationPrivacyChooser() },
            onSkip = onSkip,
            onCheckInitialBatteryState = onCheckInitialBatteryState,
            onRefreshPermissionState = onRefreshPermissionState,
            onCurrentPageChange = onCurrentPageChange,
            onDisplayNameChange = onDisplayNameChange,
            onInterfaceToggle = onInterfaceToggle,
            onRequestBlePermissions = onRequestBlePermissions,
            onNotificationPermissionResult = onNotificationPermissionResult,
            onEnableBatteryOptimization = onEnableBatteryOptimization,
            onCrashReportingToggle = onCrashReportingToggle,
            onStartMessaging = onStartMessaging,
        )
    }
}

/**
 * Local stand-in shape for `:app`'s `NotificationPrivacyChooser` (which stays in
 * `:app` — see the extraction seam decisions): the same radio-row structure the
 * real component renders, with the level labels as literals so the accessibility
 * tree the semantics goldens pin is identical without an `:app` dependency.
 */
@Composable
fun TestNotificationPrivacyChooser(
    selectedOrdinal: Int = 0,
    onSelect: (Int) -> Unit = {},
) {
    val labels =
        listOf(
            "Name and message" to "Notifications show the sender's name and the message text.",
            "Name only" to "Notifications show the sender's name, never the message text.",
            "No name or message" to "Notifications only say that a message arrived.",
        )
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .selectableGroup(),
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(4.dp),
    ) {
        labels.forEachIndexed { index, (name, description) ->
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .selectable(
                            selected = index == selectedOrdinal,
                            enabled = true,
                            role = Role.RadioButton,
                            onClick = { onSelect(index) },
                        )
                        .padding(vertical = 6.dp),
                verticalAlignment = Alignment.Top,
            ) {
                RadioButton(
                    selected = index == selectedOrdinal,
                    // Row handles the click; null keeps a single accessibility target.
                    onClick = null,
                    enabled = true,
                    modifier = Modifier.padding(end = 12.dp),
                )
                Column {
                    Text(
                        text = name,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
