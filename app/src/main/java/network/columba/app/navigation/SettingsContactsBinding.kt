package network.columba.app.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import network.columba.app.viewmodel.SettingsState
import network.columba.app.viewmodel.SettingsViewModel

/**
 * Settings-destination contacts binding.
 *
 * Collects [SettingsViewModel.requesterContacts] with the enclosing
 * destination's lifecycle and overlays it onto the collected settings state,
 * solely for the SettingsScreen destination (`settingsState.copy(contacts =
 * requesterContacts)`). The globally observed settings state never carries the
 * contact list, so the contact/announce/conversation Room join only runs while
 * the Settings entry is composed.
 *
 * Shared by `MainActivity` and `RequesterContactsRouteBindingTest` so the
 * route-binding test exercises the production binding, not a copy: removing
 * either the destination-scoped collection or the contacts overlay fails the
 * route test.
 */
@Composable
fun SettingsContactsState(
    settingsState: SettingsState,
    settingsViewModel: SettingsViewModel,
): SettingsState {
    val requesterContacts by settingsViewModel.requesterContacts.collectAsStateWithLifecycle()
    return settingsState.copy(contacts = requesterContacts)
}
