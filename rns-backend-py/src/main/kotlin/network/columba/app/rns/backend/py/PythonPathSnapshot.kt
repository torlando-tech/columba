package network.columba.app.rns.backend.py

import org.json.JSONObject

internal data class PathTableEntry(
    val hash: String,
    val hops: Int?,
    val interfaceName: String?,
)

internal data class PathTableSnapshot(
    val entries: List<PathTableEntry>,
    val error: String?,
)

internal data class NextHopSnapshot(
    val name: String?,
    val error: String?,
)

internal data class TransportDiagnosticsSnapshot(
    val pathTableSize: Int,
    val announceTableSize: Int,
    val linkTableSize: Int,
)

internal fun parsePathTableSnapshot(json: String?): PathTableSnapshot? {
    val root = json?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return null
    val error = root.pathError()
    val paths = root.optJSONArray("paths")
    return when {
        error != null -> PathTableSnapshot(emptyList(), error)
        paths == null -> null
        else -> {
            val entries =
                (0 until paths.length()).mapNotNull { index ->
                    val row = paths.optJSONObject(index) ?: return@mapNotNull null
                    val hash = row.pathString("hash") ?: return@mapNotNull null
                    val hops =
                        if (row.has("hops") && !row.isNull("hops")) {
                            row.optInt("hops")
                        } else {
                            null
                        }
                    PathTableEntry(hash, hops, row.pathString("interface"))
                }
            PathTableSnapshot(entries, null)
        }
    }
}

internal fun parseNextHopSnapshot(json: String?): NextHopSnapshot? {
    val root = json?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return null
    val error = root.pathError()
    return when {
        error != null -> NextHopSnapshot(null, error)
        else -> {
            val name =
                if (root.has("name") && !root.isNull("name")) {
                    root.pathString("name")
                } else {
                    null
                }
            NextHopSnapshot(name, null)
        }
    }
}

internal fun parseTransportEnabledSnapshot(json: String?): Boolean? {
    val root = json?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return null
    return when {
        root.pathError() != null || !root.has("transport_enabled") || root.isNull("transport_enabled") -> null
        else -> root.optBoolean("transport_enabled")
    }
}

internal fun parseTransportDiagnosticsSnapshot(json: String?): TransportDiagnosticsSnapshot? {
    val root = json?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return null
    return when {
        root.pathError() != null -> null
        !root.has("path_table_size") || root.isNull("path_table_size") -> null
        !root.has("announce_table_size") || root.isNull("announce_table_size") -> null
        !root.has("link_table_size") || root.isNull("link_table_size") -> null
        else ->
            TransportDiagnosticsSnapshot(
                pathTableSize = root.optInt("path_table_size"),
                announceTableSize = root.optInt("announce_table_size"),
                linkTableSize = root.optInt("link_table_size"),
            )
    }
}

private fun JSONObject.pathError(): String? =
    if (has("error") && !isNull("error")) optString("error").takeIf { it.isNotBlank() } else null

private fun JSONObject.pathString(key: String): String? =
    if (has(key) && !isNull(key)) optString(key).takeIf { it.isNotEmpty() && it != "None" } else null
