package network.columba.app.ui.screens.onboarding

import androidx.annotation.StringRes
import network.columba.app.ui.R

/**
 * Interface types that can be enabled during onboarding.
 * Simplified version of the full InterfaceConfig for user selection.
 */
enum class OnboardingInterfaceType(
    @param:StringRes val displayNameRes: Int,
    @param:StringRes val descriptionRes: Int,
    @param:StringRes val secondaryDescriptionRes: Int? = null,
) {
    AUTO(
        displayNameRes = R.string.onboarding_iface_wifi_name,
        descriptionRes = R.string.onboarding_iface_wifi_desc,
        secondaryDescriptionRes = R.string.onboarding_iface_wifi_secondary,
    ),
    BLE(
        displayNameRes = R.string.onboarding_iface_ble_name,
        descriptionRes = R.string.onboarding_iface_ble_desc,
        secondaryDescriptionRes = R.string.onboarding_iface_ble_secondary,
    ),
    TCP(
        displayNameRes = R.string.onboarding_iface_tcp_name,
        descriptionRes = R.string.onboarding_iface_tcp_desc,
        secondaryDescriptionRes = R.string.onboarding_iface_tcp_secondary,
    ),
    RNODE(
        displayNameRes = R.string.onboarding_iface_lora_name,
        descriptionRes = R.string.onboarding_iface_lora_desc,
        secondaryDescriptionRes = R.string.onboarding_iface_lora_secondary,
    ),
}

/**
 * Ordered onboarding pages. [CRASH_REPORTING] is only present in the `sentry` flavor
 * (gated by BuildConfig.CRASH_REPORTING_AVAILABLE when the page list is built).
 */
enum class OnboardingPage {
    WELCOME,
    IDENTITY,
    CONNECTIVITY,
    PERMISSIONS,
    CRASH_REPORTING,
    COMPLETE,
}

/**
 * Build the ordered list of onboarding pages for the current build flavor. The crash
 * reporting opt-in page is omitted entirely when crash reporting is not available.
 */
fun onboardingPages(crashReportingAvailable: Boolean): List<OnboardingPage> =
    OnboardingPage.entries.filter {
        it != OnboardingPage.CRASH_REPORTING || crashReportingAvailable
    }
