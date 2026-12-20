package network.columba.app.viewmodel

/** Reasons a Call-again / Call action can fail before or during initiation. */
enum class CallInitiationFailure {
    INVALID_IDENTITY,
    LOCAL_IDENTITY_CHANGED,
    REMOTE_IDENTITY_UNAVAILABLE,
    BLOCKED_IDENTITY,
    TELEPHONY_DESTINATION_UNAVAILABLE,
    MICROPHONE_PERMISSION_DENIED,
    SERVICE_FAILURE,
}
