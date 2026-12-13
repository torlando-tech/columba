package network.columba.app.viewmodel

/**
 * Input mode for the "New call" flow.
 */
enum class NewCallInputMode {
    /** User enters a Reticulum identity hash; the lxst.telephony destination is derived. */
    IDENTITY_HASH,

    /** User enters the lxst.telephony destination hash directly. */
    LXST_DESTINATION_HASH,
}
