package network.columba.app.viewmodel

import androidx.annotation.StringRes
import network.columba.app.data.model.EnrichedContact
import network.columba.app.ui.R

/**
 * Fallback classification for add-contact failures. The UI shows
 * [AddContactResult.Error.detail] verbatim when present (validator or
 * exception text), otherwise the localized string for the reason.
 */
enum class AddContactErrorReason {
    UNKNOWN,
    UNEXPECTED,
}

@StringRes
fun AddContactErrorReason.messageResource(): Int =
    when (this) {
        AddContactErrorReason.UNKNOWN -> R.string.error_unknown
        AddContactErrorReason.UNEXPECTED -> R.string.contacts_unexpected_error
    }

/**
 * Result of adding a contact via the new unified input method.
 */
sealed class AddContactResult {
    /**
     * Contact was added successfully with full identity (immediately active).
     */
    object Success : AddContactResult()

    /**
     * Contact was added with pending identity status.
     * Network search has been initiated to resolve the public key.
     */
    object PendingIdentity : AddContactResult()

    /**
     * Contact already exists in the contact list.
     */
    data class AlreadyExists(
        val existingContact: EnrichedContact,
    ) : AddContactResult()

    /**
     * An error occurred while adding the contact. [detail] (validator or
     * exception text) is rendered verbatim when present; otherwise the UI
     * resolves [reason] to a string resource.
     */
    data class Error(
        val reason: AddContactErrorReason,
        val detail: UiMessage? = null,
    ) : AddContactResult()
}

/**
 * Data class for grouping contacts by section (relay, pinned, all)
 */
@androidx.compose.runtime.Immutable
data class ContactGroups(
    // Current relay (if any)
    val relay: EnrichedContact?,
    val pinned: List<EnrichedContact>,
    val all: List<EnrichedContact>,
)

/**
 * UI state for the Contacts tab, including loading status.
 */
data class ContactsState(
    val groupedContacts: ContactGroups = ContactGroups(null, emptyList(), emptyList()),
    val isLoading: Boolean = true,
)
