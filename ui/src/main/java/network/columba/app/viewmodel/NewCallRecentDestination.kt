package network.columba.app.viewmodel

/** A recently called destination offered for one-tap redial on the mode picker. */
data class NewCallRecentDestination(
    val hash: String,
    val mode: NewCallInputMode,
    val label: String,
    val iconName: String? = null,
    val iconForegroundColor: String? = null,
    val iconBackgroundColor: String? = null,
)
