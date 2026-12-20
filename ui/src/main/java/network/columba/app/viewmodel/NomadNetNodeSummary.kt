package network.columba.app.viewmodel

/**
 * How a NomadNet node is named and drawn: announce data (name, node type,
 * profile icon) with the user's contact nickname taking precedence over the
 * announce name — the same precedence Contacts uses. Null when the node has
 * never announced and is not a contact, so callers fall back to the hash.
 */
data class NomadNetNodeSummary(
    val displayName: String?,
    val nodeType: String?,
    val iconName: String?,
    val iconForegroundColor: String?,
    val iconBackgroundColor: String?,
)
