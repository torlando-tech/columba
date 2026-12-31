package network.columba.app.ui.screens.onboarding

import androidx.compose.runtime.Immutable
import network.columba.app.data.model.NotificationPrivacyLevel
import network.columba.app.viewmodel.UiMessage

/**
 * State for the paged onboarding flow.
 */
@Immutable
data class OnboardingState(
    val currentPage: Int = 0,
    val displayName: String = "",
    val selectedInterfaces: Set<OnboardingInterfaceType> = setOf(OnboardingInterfaceType.AUTO),
    val notificationsEnabled: Boolean = false,
    val notificationsGranted: Boolean = false,
    val batteryOptimizationExempt: Boolean = false,
    val notificationPrivacyLevel: NotificationPrivacyLevel = NotificationPrivacyLevel.DEFAULT,
    val crashReportingEnabled: Boolean = false,
    val isSaving: Boolean = false,
    val isLoading: Boolean = true,
    val hasCompletedOnboarding: Boolean = false,
    val error: UiMessage? = null,
    val blePermissionsGranted: Boolean = false,
    val blePermissionsDenied: Boolean = false,
    val connectionPrompt: ConnectionPrompt? = null,
    val checkingEndpoint: String? = null,
    val tcpAttemptedHosts: Set<String> = emptySet(),
)

/** A null endpoint means the service could not apply the configuration. */
@Immutable
data class ConnectionPrompt(
    val endpoint: String?,
    val alternative: String? = null,
)
