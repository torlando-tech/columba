package network.columba.app.util
import network.columba.app.domain.util.HexCodec

/**
 * Utility functions for hex string conversion.
 * Provides extension functions for converting between ByteArray and hex strings.
 */
object HexUtils {
    /**
     * Convert a ByteArray to a lowercase hex string.
     * Each byte is converted to a 2-character hex representation.
     *
     * @return Lowercase hex string representation
     */
    fun ByteArray.toHexString(): String = HexCodec.encode(this)

    /**
     * Convert a hex string to a ByteArray.
     * The string must have an even number of characters.
     *
     * @return ByteArray parsed from the hex string
     * @throws NumberFormatException if string contains invalid hex characters
     */
    fun String.hexStringToByteArray(): ByteArray = HexCodec.decodeChunkedPadded(this)

    /**
     * Convert a hex string to a ByteArray, handling spaces and mixed case.
     * Spaces are removed and the string is lowercased before parsing.
     *
     * @return ByteArray parsed from the hex string
     * @throws IllegalArgumentException if string has odd length after removing spaces
     * @throws NumberFormatException if string contains invalid hex characters
     */
    fun hexToBytes(hex: String): ByteArray = HexCodec.decodeIgnoringSpacesStrict(hex)
}
