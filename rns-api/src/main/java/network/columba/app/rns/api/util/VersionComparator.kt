package network.columba.app.rns.api.util

/**
 * Small semver-style comparator for protocol version strings carried in announce metadata.
 *
 * Parses `major.minor.patch` numeric components as integers and accepts optional
 * `-prerelease` / `+build` suffixes. Build metadata is ignored for precedence and a
 * prerelease ranks below its corresponding release (`1.3.0-rc1 < 1.3.0`). Malformed or
 * overflowing strings are rejected (fail-closed) rather than coerced.
 */
object VersionComparator {
    /** Minimum LXMF version whose propagation-node announce metadata is auto-selectable. */
    const val MIN_PROPAGATION_NODE_VERSION = "1.3.0"

    private val SEMVER_REGEX =
        Regex(
            "^(\\d+)\\.(\\d+)\\.(\\d+)" +
                "(?:-((?:[0-9A-Za-z-]+)(?:\\.[0-9A-Za-z-]+)*))?" +
                "(?:\\+[0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*)?$",
        )

    private data class ParsedVersion(
        val major: Int,
        val minor: Int,
        val patch: Int,
        val prerelease: List<String>,
    )

    /**
     * Compare [left] and [right] using semver precedence.
     *
     * Returns a negative number when left < right, zero when equal, positive when left > right,
     * or null when either input is null, malformed, or has a numeric component overflowing Int.
     */
    fun compare(
        left: String?,
        right: String?,
    ): Int? {
        if (left == null || right == null) return null
        val leftParsed = parseVersion(left)
        val rightParsed = parseVersion(right)
        if (leftParsed == null || rightParsed == null) return null
        return compareParsed(leftParsed, rightParsed)
    }

    /** True when [version] parses and is greater than or equal to [minimum]. */
    fun isAtLeast(
        version: String?,
        minimum: String = MIN_PROPAGATION_NODE_VERSION,
    ): Boolean {
        val comparison = compare(version, minimum) ?: return false
        return comparison >= 0
    }

    private fun parseVersion(version: String): ParsedVersion? {
        val match = SEMVER_REGEX.matchEntire(version) ?: return null
        val major = match.groupValues[1].toIntOrNull()
        val minor = match.groupValues[2].toIntOrNull()
        val patch = match.groupValues[3].toIntOrNull()
        if (major == null || minor == null || patch == null) return null
        val prereleaseRaw = match.groupValues[4]
        val prerelease = if (prereleaseRaw.isEmpty()) emptyList() else prereleaseRaw.split('.')
        return ParsedVersion(major, minor, patch, prerelease)
    }

    private fun compareParsed(
        left: ParsedVersion,
        right: ParsedVersion,
    ): Int {
        val coreComparison =
            compareValuesBy(left, right, { it.major }, { it.minor }, { it.patch })
        if (coreComparison != 0) return coreComparison
        return when {
            left.prerelease.isEmpty() && right.prerelease.isEmpty() -> 0
            left.prerelease.isEmpty() -> 1
            right.prerelease.isEmpty() -> -1
            else -> comparePrerelease(left.prerelease, right.prerelease)
        }
    }

    private fun comparePrerelease(
        left: List<String>,
        right: List<String>,
    ): Int {
        for (index in 0 until maxOf(left.size, right.size)) {
            val comparison =
                when {
                    index >= left.size -> -1
                    index >= right.size -> 1
                    else -> compareIdentifier(left[index], right[index])
                }
            if (comparison != 0) return comparison
        }
        return 0
    }

    private fun compareIdentifier(
        left: String,
        right: String,
    ): Int {
        val leftNumeric = left.all { it.isDigit() }
        val rightNumeric = right.all { it.isDigit() }
        return when {
            leftNumeric && rightNumeric -> compareNumericStrings(left, right)
            leftNumeric -> -1
            rightNumeric -> 1
            else -> left.compareTo(right)
        }
    }

    private fun compareNumericStrings(
        left: String,
        right: String,
    ): Int {
        val normalizedLeft = left.trimStart('0').ifEmpty { "0" }
        val normalizedRight = right.trimStart('0').ifEmpty { "0" }
        return compareValuesBy(normalizedLeft, normalizedRight, { it.length }, { it })
    }
}
