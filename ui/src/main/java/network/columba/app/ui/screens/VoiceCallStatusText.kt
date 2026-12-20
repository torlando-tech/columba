package network.columba.app.ui.screens

import androidx.annotation.StringRes
import network.columba.app.ui.R
import network.columba.app.viewmodel.CallInitiationFailure

@StringRes
internal fun CallInitiationFailure.messageResource(): Int =
    when (this) {
        CallInitiationFailure.INVALID_IDENTITY -> R.string.call_error_invalid_identity
        CallInitiationFailure.LOCAL_IDENTITY_CHANGED -> R.string.call_error_local_identity_changed
        CallInitiationFailure.REMOTE_IDENTITY_UNAVAILABLE -> R.string.call_error_remote_identity_unavailable
        CallInitiationFailure.BLOCKED_IDENTITY -> R.string.call_error_blocked_identity
        CallInitiationFailure.TELEPHONY_DESTINATION_UNAVAILABLE -> R.string.call_error_destination_unavailable
        CallInitiationFailure.MICROPHONE_PERMISSION_DENIED -> R.string.call_error_microphone_permission
        CallInitiationFailure.SERVICE_FAILURE -> R.string.call_error_service_failure
    }
