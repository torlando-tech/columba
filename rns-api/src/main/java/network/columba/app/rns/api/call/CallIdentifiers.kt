package network.columba.app.rns.api.call

/**
 * Hex identity hash of a Reticulum/LXMF identity on the call path.
 *
 * Wraps the raw hash-hex string so call-lifecycle code cannot confuse it with a
 * call attempt ID, display name, or any other stringly-typed value. The
 * constructor centralizes the non-blank invariant previously enforced inline by
 * [CallAttemptRequest].
 *
 * Not used across wire, Parcel, or Room boundaries: those seams keep the plain
 * hex string and wrap/unwrap explicitly.
 */
@JvmInline
value class IdentityHash(val value: String) {
    init {
        require(value.isNotBlank()) { "Identity hash must not be blank" }
    }

    /** Lowercase-normalized copy, the canonical form used in durable call history. */
    fun normalized(): IdentityHash = IdentityHash(value.lowercase())
}

/**
 * Service-generated identifier of a single call attempt.
 *
 * Distinguishes the attempt ID from the identity hashes and other stringly-typed
 * values flowing through the call lifecycle. Durable rows, recorder callbacks,
 * and lifecycle events keep the plain string and convert at those seams.
 */
@JvmInline
value class CallAttemptId(val value: String) {
    init {
        require(value.isNotBlank()) { "Call attempt id must not be blank" }
    }
}
