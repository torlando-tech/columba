package network.columba.app.viewmodel

/** A recently called destination offered for one-tap redial in recents. */
data class NewCallRecentDestination(
    val hash: String,
    val label: String,
    val iconName: String? = null,
    val iconForegroundColor: String? = null,
    val iconBackgroundColor: String? = null,
)
