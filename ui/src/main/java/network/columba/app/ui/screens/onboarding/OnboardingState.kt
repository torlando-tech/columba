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
    val tcpEndpoint: String? = null,
    val tcpInterfaceId: Long? = null,
    val verificationPending: Boolean = false,
    val interfacesReadOnly: Boolean = false,
    val sharedInstanceOwnershipResolved: Boolean = false,
    val verification: OnboardingVerificationStatus = OnboardingVerificationStatus(),
)

/** Live evidence for one selected interface. Unknown is not a failed connection. */
@Immutable
data class OnboardingInterfaceStatus(
    val type: OnboardingInterfaceType,
    val name: String,
    val endpoint: String? = null,
    val status: OnboardingConnectionStatus = OnboardingConnectionStatus.UNKNOWN,
    val hardwareAttached: Boolean? = null,
    val peerObserved: Boolean = false,
)

enum class OnboardingConnectionStatus {
    UNKNOWN,
    WAITING,
    LISTENING,
    CONNECTED,
    UNAVAILABLE,
    ERROR,
}

enum class OnboardingRetrievalStatus {
    UNKNOWN,
    CHECKING,
    VERIFIED,
    UNAVAILABLE,
}

/** Independent service, interface, peer, and offline-retrieval evidence. */
@Immutable
data class OnboardingVerificationStatus(
    val serviceReady: Boolean? = null,
    val interfaces: List<OnboardingInterfaceStatus> = emptyList(),
    val peerObserved: Boolean = false,
    val retrieval: OnboardingRetrievalStatus = OnboardingRetrievalStatus.UNKNOWN,
    val warning: UiMessage? = null,
    val configured: Boolean = false,
)

/** A null endpoint means the service could not apply the configuration. */
@Immutable
data class ConnectionPrompt(
    val endpoint: String?,
    val alternative: String? = null,
)
