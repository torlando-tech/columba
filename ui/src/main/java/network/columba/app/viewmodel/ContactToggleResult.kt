package network.columba.app.viewmodel

import androidx.annotation.StringRes
import network.columba.app.ui.R

/**
 * Why a contact add/remove failed; the UI resolves the reason to a string
 * resource. [ContactToggleResult.Error.detail] (raw exception text) takes
 * precedence when present.
 */
enum class ContactToggleErrorReason {
    IDENTITY_NOT_AVAILABLE,
    UPDATE_FAILED,
    SAVE_FAILED,
    REMOVE_FAILED,
}

@StringRes
fun ContactToggleErrorReason.messageResource(): Int =
    when (this) {
        ContactToggleErrorReason.IDENTITY_NOT_AVAILABLE -> R.string.contact_toggle_identity_not_available
        ContactToggleErrorReason.UPDATE_FAILED -> R.string.contact_toggle_update_failed
        ContactToggleErrorReason.SAVE_FAILED -> R.string.contact_toggle_save_failed
        ContactToggleErrorReason.REMOVE_FAILED -> R.string.contact_toggle_remove_failed
    }

/**
 * Result of a contact toggle operation.
 */
sealed class ContactToggleResult {
    /** Contact was successfully added */
    data object Added : ContactToggleResult()

    /** Contact was successfully removed */
    data object Removed : ContactToggleResult()

    /**
     * Operation failed. The UI shows [detail] verbatim when present, otherwise
     * the localized string for [reason].
     */
    data class Error(
        val reason: ContactToggleErrorReason,
        val detail: String? = null,
    ) : ContactToggleResult()
}
