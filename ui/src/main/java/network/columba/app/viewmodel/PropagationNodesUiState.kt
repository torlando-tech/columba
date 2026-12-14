package network.columba.app.viewmodel

import network.columba.app.ui.components.PropagationNodeRow

/**
 * Pure UI state for the preferred-propagation-nodes screen.
 *
 * @property list The ordered preferred list, with [PropagationNodeRow.isActive]
 *   set on the entry that currently backs the router's active relay.
 * @property activeHash The destination hash of the currently-active relay (the
 *   one actually pushed to the Python/LXMF layer), or null if none.
 * @property activeName Display name of the active relay, or null.
 * @property canImportCurrent Whether the one-time "import your current relay"
 *   affordance should be shown (list is empty, a relay exists, and the offer
 *   has not already been made).
 */
data class PropagationNodesUiState(
    val list: List<PropagationNodeRow> = emptyList(),
    val activeHash: String? = null,
    val activeName: String? = null,
    val canImportCurrent: Boolean = false,
)
