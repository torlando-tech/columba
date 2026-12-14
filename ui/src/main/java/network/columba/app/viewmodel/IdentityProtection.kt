package network.columba.app.viewmodel

/**
 * How the active identity's key is protected, and therefore which unlock
 * paths the lock screen may offer. Pure UI-facing classification moved to
 * :ui with the LockScreen; [AppUnlockViewModel] remains :app-resident.
 */
enum class IdentityProtection {
    /** Not yet read — the lock screen must not offer any unlock path yet. */
    LOADING,

    /** Key is device-only encrypted: device credential alone can unlock it. */
    NOT_PROTECTED,

    /** Key is password-wrapped: only the identity password can decrypt it. */
    PROTECTED,
}
