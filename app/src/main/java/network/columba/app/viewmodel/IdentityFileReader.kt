package network.columba.app.viewmodel

import network.columba.app.R
import network.columba.app.data.crypto.IdentityKeyEncryptor
import java.io.InputStream

/**
 * Raised when an imported identity file fails structural validation. Carries
 * the localized message as a [UiMessage] resource so render sites resolve it
 * without string interpolation.
 */
class IdentityFileInvalidException(
    val uiMessage: UiMessage,
    cause: Throwable? = null,
) : Exception(cause)

internal object IdentityFileReader {
    const val IDENTITY_BYTES = 64

    /** 124-byte portable password blob (v3), exported by this app. */
    const val PORTABLE_BLOB_SIZE = IdentityKeyEncryptor.PORTABLE_BLOB_SIZE
    private const val PROBE_BYTES = PORTABLE_BLOB_SIZE + 1

    /** A successfully parsed identity file: native key material or a portable blob. */
    internal sealed interface Parsed {
        /** Plaintext 64-byte keypair (X25519_prv ‖ Ed25519_prv). */
        data class NativeKey(val keyData: ByteArray) : Parsed

        /** Password-wrapped portable blob; needs the identity password to unwrap. */
        data class Portable(val portableBlob: ByteArray) : Parsed
    }

    fun read(input: InputStream): Result<Parsed> =
        runCatching {
            val probe = ByteArray(PROBE_BYTES)
            var count = 0
            while (count < probe.size) {
                val read = input.read(probe, count, probe.size - count)
                if (read <= 0) break
                count += read
            }
            when (count) {
                IDENTITY_BYTES -> Parsed.NativeKey(probe.copyOf(IDENTITY_BYTES))
                PORTABLE_BLOB_SIZE -> Parsed.Portable(probe.copyOf(PORTABLE_BLOB_SIZE))
                in PORTABLE_BLOB_SIZE + 1..Int.MAX_VALUE -> {
                    throw IdentityFileInvalidException(UiMessage.Text(R.string.identity_file_error_too_large))
                }
                else -> {
                    throw IdentityFileInvalidException(
                        UiMessage.Text(R.string.identity_file_error_wrong_size, listOf(count)),
                    )
                }
            }
        }
}
