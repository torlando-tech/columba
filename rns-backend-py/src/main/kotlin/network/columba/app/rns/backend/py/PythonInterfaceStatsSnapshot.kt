package network.columba.app.rns.backend.py

import org.json.JSONObject

internal fun interfaceStatsFromSnapshot(
    interfaces: List<Map<String, Any>>,
    interfaceName: String,
): Map<String, Any>? =
    interfaces.firstOrNull { it["name"] == interfaceName }?.let(::interfaceStatsFromSnapshotRow)

private val interfaceStatsOptionalKeys =
    setOf(
        "hash",
        "parent_hash",
        "rxs",
        "txs",
        "rx_rate_available",
        "tx_rate_available",
        "observed_at_ms",
        "source_scope",
        "rate_source",
        "counters_available",
    )

private val interfaceStatsSnapshotKeys =
    setOf(
        "name",
        "short_name",
        "type",
        "interface_class",
        "online",
        "parent_name",
        "can_send",
        "status_reason",
        "battery",
        "mode",
        "is_rnode",
        "rx_bytes",
        "tx_bytes",
    ) + interfaceStatsOptionalKeys

internal fun interfaceStatsFromSnapshotRow(row: Map<String, Any>): Map<String, Any> {
    val result =
        linkedMapOf<String, Any>(
            "online" to (row["online"] as? Boolean ?: false),
            "rxb" to ((row["rx_bytes"] as? Number)?.toLong() ?: 0L),
            "txb" to ((row["tx_bytes"] as? Number)?.toLong() ?: 0L),
        )
    for (key in interfaceStatsOptionalKeys) {
        row[key]?.let { result[key] = it }
    }
    return result
}

/** Parse the ordered candidates emitted by serialize_interface_stats. */
internal fun targetedInterfaceStatsFromJson(
    interfaceName: String,
    json: String?,
): Map<String, Any>? {
    val root = json?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return null
    val matches = root.optJSONArray("matches") ?: return null
    val observedAtMs = root.optionalLong("observed_at_ms")
    val sourceScope = root.nullableString("source_scope")
    return (0 until matches.length())
        .asSequence()
        .mapNotNull {
            matches.optJSONObject(it)?.targetedStatsFor(interfaceName, observedAtMs, sourceScope)
        }
        .firstOrNull()
}

private fun JSONObject.targetedStatsFor(
    interfaceName: String,
    observedAtMs: Long?,
    sourceScope: String?,
): Map<String, Any>? {
    val className = nullableString("className")
    val rawName = nullableString("rawName")
    val stats = optJSONObject("stats")
    if (className == null || rawName == null || stats == null) return null
    if (targetedDisplayName(this, className, rawName) != interfaceName) return null
    return stats.targetedStatsResult(
        observedAtMs = observedAtMs,
        sourceScope = sourceScope,
        hash = nullableString("hash"),
        parentHash = nullableString("parent_hash"),
    )
}

private fun targetedDisplayName(
    row: JSONObject,
    className: String,
    rawName: String,
): String {
    if (className != "LocalServerInterface" && className != "LocalClientInterface") return rawName
    return formatLocalInterfaceLabel(
        pyClassName = className,
        bindPort = row.nullableString("bind_port"),
        socketPath = row.nullableString("socket_path"),
        targetIp = row.nullableString("target_ip"),
        targetPort = row.nullableString("target_port"),
        rawName = rawName,
    ).first
}

private fun JSONObject.targetedStatsResult(
    observedAtMs: Long?,
    sourceScope: String?,
    hash: String?,
    parentHash: String?,
): Map<String, Any> {
    val result =
        linkedMapOf<String, Any>(
            "online" to optBoolean("online", false),
            "rxb" to optLong("rxb", 0L),
            "txb" to optLong("txb", 0L),
        )
    for (key in interfaceStatsOptionalKeys) {
        targetedOptionalValue(key)?.let { result[key] = it }
    }
    hash?.let { result["hash"] = it }
    parentHash?.let { result["parent_hash"] = it }
    observedAtMs?.let { result["observed_at_ms"] = it }
    sourceScope?.let { result["source_scope"] = it }
    return result
}

private fun JSONObject.targetedOptionalValue(key: String): Any? =
    when (key) {
        "hash", "parent_hash" -> nullableString(key)
        "rxs", "txs" -> if (has(key) && !isNull(key)) optDouble(key) else null
        else -> if (has(key) && !isNull(key)) get(key) else null
    }

internal data class InterfaceStatsSnapshot(
    val interfaces: List<Map<String, Any>>,
    val transportEnabled: Boolean?,
)

/** Parse the projected bulk snapshot without exposing the upstream dictionary. */
internal fun interfaceStatsSnapshotFromJson(json: String?): List<Map<String, Any>> =
    parseInterfaceStatsSnapshot(json)?.interfaces.orEmpty()

internal fun parseInterfaceStatsSnapshot(json: String?): InterfaceStatsSnapshot? {
    val root = json?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return null
    val error = root.optString("error")
    val interfaces = root.optJSONArray("interfaces")
    return when {
        error.isNotBlank() || interfaces == null -> null
        else -> {
            val observedAtMs = root.optionalLong("observed_at_ms")
            val sourceScope = root.nullableString("source_scope")
            InterfaceStatsSnapshot(
                interfaces =
                    (0 until interfaces.length()).mapNotNull { index ->
                        interfaces.optJSONObject(index)?.snapshotRow(observedAtMs, sourceScope)
                    },
                transportEnabled = root.optionalBoolean("transport_enabled"),
            )
        }
    }
}

private fun JSONObject.snapshotRow(
    observedAtMs: Long?,
    sourceScope: String?,
): Map<String, Any> {
    val result = linkedMapOf<String, Any>()
    for (key in interfaceStatsSnapshotKeys) {
        if (!has(key) || isNull(key)) continue
        val value =
            when (key) {
                "rx_bytes", "tx_bytes" -> optLong(key)
                "rxs", "txs" -> optDouble(key)
                "online", "can_send", "is_rnode", "rx_rate_available", "tx_rate_available", "counters_available" ->
                    optBoolean(key)
                "battery", "mode" -> optInt(key)
                else -> optString(key)
            }
        result[key] = value
    }
    observedAtMs?.let { result["observed_at_ms"] = it }
    sourceScope?.let { result["source_scope"] = it }
    return result
}

private fun JSONObject.optionalLong(key: String): Long? =
    if (has(key) && !isNull(key)) optLong(key) else null

private fun JSONObject.optionalBoolean(key: String): Boolean? =
    if (has(key) && !isNull(key)) optBoolean(key) else null

private fun JSONObject.nullableString(key: String): String? =
    if (has(key) && !isNull(key)) optString(key).takeIf { it.isNotEmpty() } else null
