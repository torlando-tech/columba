package network.columba.app.ui.screens

/** Actions exclusive to New message. The voice picker supplies its own recents. */
class MessageSearchActions(
    val onContacts: () -> Unit,
    val onConnections: () -> Unit,
    val onShare: (() -> Unit)?,
)
