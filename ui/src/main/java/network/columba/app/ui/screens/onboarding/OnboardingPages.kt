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

/** Both flavors finish setup immediately after choosing connections. */
enum class OnboardingPage {
    WELCOME,
    IDENTITY,
    CONNECTIVITY,
    COMPLETE,
}
