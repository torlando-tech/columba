package network.columba.app.domain.util

/**
 * Shared byte/hex conversion for every Columba module.
 *
 * Placement: `:domain` is the leaf module below `:data`, `:rns-api`, `:app`,
 * `:rns-host`, `:ui`, and both RNS backends, so every consumer can import this
 * without reversing a Gradle dependency edge.
 *
 * Encoding sizes the output once and writes a digit lookup table directly into
 * one char array; there are no per-byte formatters or boxed byte lists.
 *
 * Decoding scans the input directly. The canonical strict decoders keep the
 * legacy chunked `toInt(16)` acceptance/error semantics that existing callers
 * and stored hashes rely on, including leading chunk signs and Unicode decimal
 * digits. Callers whose historical contract differed use the explicitly named
 * adapters below rather than local copies.
 */
object HexCodec {
    private val LOWER_DIGITS = "0123456789abcdef".toCharArray()
    private val UPPER_DIGITS = "0123456789ABCDEF".toCharArray()

    // ---------------------------------------------------------------------
    // Encoding
    // ---------------------------------------------------------------------

    /** Canonical lowercase hex for the whole array. */
    fun encode(bytes: ByteArray): String = encode(bytes, 0, bytes.size)

    /** Canonical lowercase hex for `count` bytes starting at `offset`. */
    fun encode(
        bytes: ByteArray,
        offset: Int,
        count: Int,
    ): String {
        val chars = CharArray(count * 2)
        var charIndex = 0
        val end = offset + count
        var byteIndex = offset
        while (byteIndex < end) {
            val value = bytes[byteIndex++].toInt() and 0xFF
            chars[charIndex++] = LOWER_DIGITS[value ushr 4]
            chars[charIndex++] = LOWER_DIGITS[value and 0x0F]
        }
        return String(chars)
    }

    /** Canonical uppercase hex for the whole array. */
    fun encodeUpper(bytes: ByteArray): String = encodeUpper(bytes, 0, bytes.size)

    /** Canonical uppercase hex for `count` bytes starting at `offset`. */
    fun encodeUpper(
        bytes: ByteArray,
        offset: Int,
        count: Int,
    ): String {
        val chars = CharArray(count * 2)
        var charIndex = 0
        val end = offset + count
        var byteIndex = offset
        while (byteIndex < end) {
            val value = bytes[byteIndex++].toInt() and 0xFF
            chars[charIndex++] = UPPER_DIGITS[value ushr 4]
            chars[charIndex++] = UPPER_DIGITS[value and 0x0F]
        }
        return String(chars)
    }

    /** Canonical lowercase hex for a list of bytes. */
    fun encodeList(bytes: List<Byte>): String {
        val chars = CharArray(bytes.size * 2)
        var charIndex = 0
        for (byte in bytes) {
            val value = byte.toInt() and 0xFF
            chars[charIndex++] = LOWER_DIGITS[value ushr 4]
            chars[charIndex++] = LOWER_DIGITS[value and 0x0F]
        }
        return String(chars)
    }

    /**
     * Byte-slice hex with a separator between bytes and an optional prefix.
     * `encodeDelimited(bytes, 0, bytes.size, " ", uppercase = true)` matches
     * `joinToString(" ") { "%02X".format(...) }` without per-byte allocations.
     */
    fun encodeDelimited(
        bytes: ByteArray,
        offset: Int,
        count: Int,
        separator: String,
        uppercase: Boolean = false,
        prefix: String = "",
    ): String {
        if (count == 0) return prefix
        val digits = if (uppercase) UPPER_DIGITS else LOWER_DIGITS
        val separatorLength = separator.length
        val chars = CharArray(prefix.length + count * 2 + (count - 1) * separatorLength)
        var charIndex = 0
        var prefixIndex = 0
        while (prefixIndex < prefix.length) {
            chars[charIndex++] = prefix[prefixIndex++]
        }
        val end = offset + count
        var byteIndex = offset
        while (byteIndex < end) {
            val value = bytes[byteIndex].toInt() and 0xFF
            chars[charIndex++] = digits[value ushr 4]
            chars[charIndex++] = digits[value and 0x0F]
            byteIndex++
            if (byteIndex < end) {
                var separatorIndex = 0
                while (separatorIndex < separatorLength) {
                    chars[charIndex++] = separator[separatorIndex++]
                }
            }
        }
        return String(chars)
    }

    /** Uppercase two-digit hex for one byte (version-byte error messages). */
    fun encodeUpperByte(byte: Byte): String {
        val value = byte.toInt() and 0xFF
        return String(
            charArrayOf(
                UPPER_DIGITS[value ushr 4],
                UPPER_DIGITS[value and 0x0F],
            ),
        )
    }

    /** Stream lowercase hex through an [Appendable] (O(1) extra memory). */
    fun writeHex(
        bytes: ByteArray,
        out: Appendable,
    ) {
        var index = 0
        while (index < bytes.size) {
            val value = bytes[index++].toInt() and 0xFF
            out.append(LOWER_DIGITS[value ushr 4])
            out.append(LOWER_DIGITS[value and 0x0F])
        }
    }

    // ---------------------------------------------------------------------
    // Canonical strict decoding
    // ---------------------------------------------------------------------

    /**
     * Canonical strict decode: mixed case, even length, no whitespace or signs.
     *
     * Preserves the previous [HexExt] error contract: odd length throws
     * [IllegalArgumentException] with the documented `take(32)` detail; invalid
     * chunks throw [NumberFormatException] (a subclass of
     * [IllegalArgumentException]).
     */
    fun decodeStrict(hex: String): ByteArray {
        val length = hex.length
        if ((length and 1) != 0) {
            throw IllegalArgumentException(
                "Hex string must have even length: \"${hex.take(32)}\" (length=$length)",
            )
        }
        return decodeEvenPairs(hex)
    }

    /** Strict decode returning null for odd length or invalid chunks. */
    fun decodeStrictOrNull(hex: String): ByteArray? {
        val length = hex.length
        if ((length and 1) != 0) return null
        val result = ByteArray(length / 2)
        var byteIndex = 0
        var charIndex = 0
        while (charIndex < length) {
            val pair = parsePairOrNull(hex, charIndex) ?: return null
            result[byteIndex++] = pair.toByte()
            charIndex += 2
        }
        return result
    }

    /**
     * Strict decode for callers that already validated even length. An invalid
     * chunk throws [NumberFormatException], matching chunked `toInt(16)`.
     */
    fun decodeStrictEven(hex: String): ByteArray = decodeEvenPairs(hex)

    /**
     * Strict decode using `Character.digit` and `require`-style messages.
     * Preserves the `MessageMapper` attachment decoder's rejection of signs
     * while still accepting Unicode decimal digits.
     */
    fun decodeCharacterDigitStrictEven(hex: String): ByteArray {
        val length = hex.length
        val result = ByteArray(length / 2)
        var charIndex = 0
        var byteIndex = 0
        while (charIndex < length) {
            val high = Character.digit(hex[charIndex], 16)
            val low = Character.digit(hex[charIndex + 1], 16)
            require(high != -1 && low != -1) { "Invalid hex character at position $charIndex" }
            result[byteIndex++] = ((high shl 4) or low).toByte()
            charIndex += 2
        }
        return result
    }

    /**
     * Strict Character.digit decoder for the MessageMapper attachment contract:
     * rejects signs and invalid digits with IllegalArgumentException, preserves
     * the legacy odd-length message, and accepts Unicode decimal digits.
     */
    fun decodeCharacterDigitStrict(hex: String): ByteArray {
        val length = hex.length
        require(length % 2 == 0) { "Hex string must have even length, got: $length" }
        return decodeCharacterDigitStrictEven(hex)
    }

    /**
     * Nullable Character.digit decoder for the AudioAttachmentLoader contract:
     * odd length and any invalid digit return null, signs are rejected, and
     * Unicode decimal digits are accepted.
     */
    fun decodeCharacterDigitStrictOrNull(hex: String): ByteArray? {
        val length = hex.length
        if ((length and 1) != 0) return null
        val result = ByteArray(length / 2)
        var charIndex = 0
        var byteIndex = 0
        while (charIndex < length) {
            val high = Character.digit(hex[charIndex], 16)
            val low = Character.digit(hex[charIndex + 1], 16)
            if (high < 0 || low < 0) return null
            result[byteIndex++] = ((high shl 4) or low).toByte()
            charIndex += 2
        }
        return result
    }

    // ---------------------------------------------------------------------
    // Explicit legacy-contract adapters
    // ---------------------------------------------------------------------

    /**
     * Legacy `chunked(2).map { it.toInt(16).toByte() }` adapter: an odd trailing
     * character is parsed as a standalone chunk (its numeric value becomes the
     * low byte, not a high nibble). Used where an existing public/private helper
     * accepted odd input; preserving it avoids narrowing accepted text.
     */
    fun decodeChunkedPadded(hex: String): ByteArray {
        val length = hex.length
        val result = ByteArray((length + 1) / 2)
        var charIndex = 0
        var byteIndex = 0
        while (charIndex + 1 < length) {
            result[byteIndex++] = parsePairOrThrow(hex, charIndex).toByte()
            charIndex += 2
        }
        if (charIndex < length) {
            result[byteIndex] = parseSingleOrThrow(hex, charIndex).toByte()
        }
        return result
    }

    /**
     * Legacy `ByteArray(length / 2) { substring(...).toInt(16) }` adapter:
     * reads floor-length pairs and ignores an odd trailing character completely.
     */
    fun decodeTruncatedPairs(hex: String): ByteArray {
        val pairCount = hex.length / 2
        val result = ByteArray(pairCount)
        var charIndex = 0
        var byteIndex = 0
        while (byteIndex < pairCount) {
            result[byteIndex++] = parsePairOrThrow(hex, charIndex).toByte()
            charIndex += 2
        }
        return result
    }

    /**
     * Legacy `hex.replace(" ", "").lowercase()` + even length + chunked
     * `toInt(16)` adapter for the spaces-tolerant app helper.
     */
    fun decodeIgnoringSpacesStrict(hex: String): ByteArray {
        val length = hex.length
        var nonSpaceCount = 0
        var index = 0
        while (index < length) {
            if (hex[index] != ' ') nonSpaceCount++
            index++
        }
        if ((nonSpaceCount and 1) != 0) {
            throw IllegalArgumentException("Hex string must have even length")
        }
        val result = ByteArray(nonSpaceCount / 2)
        if (nonSpaceCount == 0) return result

        var charIndex = 0
        var byteIndex = 0
        var previousChar = '\u0000'
        var havePrevious = false
        while (charIndex < length) {
            val current = hex[charIndex++]
            if (current == ' ') continue
            if (!havePrevious) {
                previousChar = current
                havePrevious = true
            } else {
                result[byteIndex++] = parsePairCharsOrThrow(previousChar, current, charIndex - 1).toByte()
                havePrevious = false
            }
        }
        return result
    }

    /**
     * Legacy UI identicon fallback:
     * `chunked(2).mapNotNull { it.toIntOrNull(16)?.toByte() }`.
     * Invalid chunks are skipped; an odd trailing chunk contributes its value
     * when valid.
     */
    fun decodeChunkedBestEffort(hex: String): ByteArray {
        val length = hex.length
        val capacity = (length + 1) / 2
        if (capacity == 0) return ByteArray(0)

        val result = ByteArray(capacity)
        var outputSize = 0
        var charIndex = 0
        while (charIndex + 1 < length) {
            val value = parsePairOrNull(hex, charIndex)
            if (value != null) result[outputSize++] = value.toByte()
            charIndex += 2
        }
        if (charIndex < length) {
            val value = parseSingleOrNull(hex, charIndex)
            if (value != null) result[outputSize++] = value.toByte()
        }
        return if (outputSize == capacity) result else result.copyOf(outputSize)
    }

    /**
     * Legacy reply-quote decoder: floor-sized output loop ignores an odd
     * trailing character; invalid nibbles contribute `Character.digit`'s -1 to
     * the arithmetic instead of failing closed.
     */
    fun decodeCharacterDigitTruncated(hex: String): ByteArray {
        val pairCount = hex.length / 2
        val result = ByteArray(pairCount)
        var charIndex = 0
        var byteIndex = 0
        while (byteIndex < pairCount) {
            val high = Character.digit(hex[charIndex], 16)
            val low = Character.digit(hex[charIndex + 1], 16)
            result[byteIndex++] = ((high shl 4) + low).toByte()
            charIndex += 2
        }
        return result
    }

    /**
     * Legacy location-marker decoder: strips literal spaces and colons, returns
     * an empty array for empty or odd input, and keeps `Character.digit`'s -1
     * arithmetic for malformed digits.
     */
    fun decodeIgnoringSpaceColonOrEmpty(hex: String): ByteArray {
        val nonSeparatorCount = countNonSeparators(hex)
        if (nonSeparatorCount == 0 || (nonSeparatorCount and 1) != 0) return ByteArray(0)
        return decodeSpaceColonPairs(hex, nonSeparatorCount)
    }

    /**
     * Legacy `LocationSharingManager` decoder: same space/colon stripping and
     * digit arithmetic as [decodeIgnoringSpaceColonOrEmpty], but an odd cleaned
     * length falls through to the second-character read and throws
     * [StringIndexOutOfBoundsException] rather than returning empty.
     */
    fun decodeIgnoringSpaceColon(hex: String): ByteArray {
        val nonSeparatorCount = countNonSeparators(hex)
        if ((nonSeparatorCount and 1) != 0) {
            throw StringIndexOutOfBoundsException("String index out of range: $nonSeparatorCount")
        }
        if (nonSeparatorCount == 0) return ByteArray(0)
        return decodeSpaceColonPairs(hex, nonSeparatorCount)
    }

    // ---------------------------------------------------------------------
    // Decoding internals (no substring/list allocation)
    // ---------------------------------------------------------------------

    private fun countNonSeparators(hex: String): Int {
        var count = 0
        var index = 0
        while (index < hex.length) {
            val char = hex[index++]
            if (char != ' ' && char != ':') count++
        }
        return count
    }

    private fun decodeSpaceColonPairs(
        hex: String,
        nonSeparatorCount: Int,
    ): ByteArray {
        val result = ByteArray(nonSeparatorCount / 2)
        var outputIndex = 0
        var previousChar = '\u0000'
        var havePrevious = false
        var index = 0
        while (index < hex.length) {
            val char = hex[index++]
            if (char == ' ' || char == ':') continue
            if (!havePrevious) {
                previousChar = char
                havePrevious = true
            } else {
                val high = Character.digit(previousChar, 16)
                val low = Character.digit(char, 16)
                result[outputIndex++] = ((high shl 4) + low).toByte()
                havePrevious = false
            }
        }
        return result
    }

    private fun decodeEvenPairs(hex: String): ByteArray {
        val length = hex.length
        val result = ByteArray(length / 2)
        var charIndex = 0
        var byteIndex = 0
        while (charIndex < length) {
            result[byteIndex++] = parsePairOrThrow(hex, charIndex).toByte()
            charIndex += 2
        }
        return result
    }

    /** ASCII fast path; fallback preserves `Integer.parseInt(..., 16)` semantics. */
    private fun parsePairOrThrow(
        hex: String,
        index: Int,
    ): Int {
        val first = hex[index]
        val second = hex[index + 1]
        val firstDigit = asciiHexDigit(first)
        val secondDigit = asciiHexDigit(second)
        if (firstDigit >= 0 && secondDigit >= 0) {
            return (firstDigit shl 4) or secondDigit
        }
        return parsePairSlow(first, second, index)
    }

    private fun parsePairCharsOrThrow(
        first: Char,
        second: Char,
        index: Int,
    ): Int {
        val firstDigit = asciiHexDigit(first)
        val secondDigit = asciiHexDigit(second)
        if (firstDigit >= 0 && secondDigit >= 0) {
            return (firstDigit shl 4) or secondDigit
        }
        return parsePairSlow(first, second, index)
    }

    private fun parsePairSlow(
        first: Char,
        second: Char,
        index: Int,
    ): Int {
        if (first == '+' || first == '-') {
            val digit = Character.digit(second, 16)
            if (digit < 0) throw NumberFormatException("Invalid hexadecimal chunk at position $index")
            return if (first == '-') -digit else digit
        }
        val high = Character.digit(first, 16)
        val low = Character.digit(second, 16)
        if (high < 0 || low < 0) {
            throw NumberFormatException("Invalid hexadecimal chunk at position $index")
        }
        return (high shl 4) or low
    }

    private fun parseSingleOrThrow(
        hex: String,
        index: Int,
    ): Int {
        val char = hex[index]
        val fast = asciiHexDigit(char)
        if (fast >= 0) return fast
        val digit = Character.digit(char, 16)
        if (digit < 0) throw NumberFormatException("Invalid hexadecimal chunk at position $index")
        return digit
    }

    /** ASCII fast path; fallback preserves Kotlin `toIntOrNull(16)` semantics. */
    private fun parsePairOrNull(
        hex: String,
        index: Int,
    ): Int? {
        val first = hex[index]
        val second = hex[index + 1]
        val firstDigit = asciiHexDigit(first)
        val secondDigit = asciiHexDigit(second)
        if (firstDigit >= 0 && secondDigit >= 0) {
            return (firstDigit shl 4) or secondDigit
        }
        return parsePairSlowOrNull(first, second)
    }

    private fun parsePairSlowOrNull(
        first: Char,
        second: Char,
    ): Int? {
        if (first == '+' || first == '-') {
            val digit = Character.digit(second, 16)
            if (digit < 0) return null
            return if (first == '-') -digit else digit
        }
        if (first < '0') return null
        val high = Character.digit(first, 16)
        val low = Character.digit(second, 16)
        if (high < 0 || low < 0) return null
        return (high shl 4) or low
    }

    private fun parseSingleOrNull(
        hex: String,
        index: Int,
    ): Int? {
        val char = hex[index]
        val fast = asciiHexDigit(char)
        if (fast >= 0) return fast
        if (char < '0') return null
        val digit = Character.digit(char, 16)
        return if (digit < 0) null else digit
    }

    private fun asciiHexDigit(char: Char): Int =
        when (char) {
            in '0'..'9' -> char.code - '0'.code
            in 'a'..'f' -> char.code - 'a'.code + 10
            in 'A'..'F' -> char.code - 'A'.code + 10
            else -> -1
        }
}
